import AVFoundation
import Capacitor
import UIKit

private struct DetectorStartConfig {
    let modelURL: URL
    let modelFilename: String
    let labels: [String]
    let threshold: Float
}

private struct DetectorConfigSnapshot {
    let generation: Int
    let config: DetectorStartConfig
    let installed: Bool
}

private final class DetectorConfigState {
    private let lock = NSLock()
    private var generation = 0
    private var config: DetectorStartConfig?
    private var installedGeneration: Int?

    func begin(_ next: DetectorStartConfig) -> DetectorConfigSnapshot {
        lock.lock()
        defer { lock.unlock() }
        generation += 1
        config = next
        installedGeneration = nil
        return DetectorConfigSnapshot(generation: generation, config: next, installed: false)
    }

    func current() -> DetectorConfigSnapshot? {
        lock.lock()
        defer { lock.unlock() }
        guard let config else { return nil }
        return DetectorConfigSnapshot(
            generation: generation,
            config: config,
            installed: installedGeneration == generation
        )
    }

    func current(_ expectedGeneration: Int) -> DetectorConfigSnapshot? {
        guard let current = current(), current.generation == expectedGeneration else { return nil }
        return current
    }

    func threshold(_ expectedGeneration: Int) -> Float? {
        current(expectedGeneration)?.config.threshold
    }

    func setThreshold(_ value: Float) -> DetectorConfigSnapshot? {
        lock.lock()
        defer { lock.unlock() }
        guard let current = config else { return nil }
        let updated = DetectorStartConfig(
            modelURL: current.modelURL,
            modelFilename: current.modelFilename,
            labels: current.labels,
            threshold: value
        )
        config = updated
        return DetectorConfigSnapshot(
            generation: generation,
            config: updated,
            installed: installedGeneration == generation
        )
    }

    func markInstalled(_ expectedGeneration: Int) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard config != nil, generation == expectedGeneration else { return false }
        installedGeneration = generation
        return true
    }
}

private final class CallOnce {
    private let lock = NSLock()
    private var completed = false
    private let call: CAPPluginCall

    init(_ call: CAPPluginCall) {
        self.call = call
    }

    func resolve(_ data: [String: Any] = [:]) {
        guard finish() else { return }
        call.resolve(data)
    }

    func reject(_ message: String, error: Error? = nil) {
        guard finish() else { return }
        call.reject(message, nil, error)
    }

    private func finish() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !completed else { return false }
        completed = true
        return true
    }
}

private final class DownloadGate {
    private let lock = NSLock()
    private var running = false

    func begin() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !running else { return false }
        running = true
        return true
    }

    func end() {
        lock.lock()
        running = false
        lock.unlock()
    }
}

@objc(NatureDetectorPlugin)
public final class NatureDetectorPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "NatureDetectorPlugin"
    public let jsName = "NatureDetector"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "start", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "downloadModel", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setThreshold", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "openSettings", returnType: CAPPluginReturnPromise),
    ]

    private let config = DetectorConfigState()
    private let downloads = DownloadGate()
    private let modelStore = ModelStore()
    private let ioQueue = DispatchQueue(label: "tw.gis.natureapp.model")
    private let permissionLock = NSLock()
    private var permissionDeniedReported = false
    private var cameraView: DetectorCameraView?

    public override func load() {
        onMain { [weak self] in self?.installCameraView() }
    }

    deinit {
        let view = cameraView
        onMain { view?.shutdown() }
    }

    @objc public func start(_ call: CAPPluginCall) {
        let completion = CallOnce(call)
        let parsed: DetectorStartConfig
        do {
            parsed = try parseConfig(call)
        } catch {
            completion.reject(error.localizedDescription, error: error)
            return
        }
        let request = config.begin(parsed)
        cameraView?.clearDetector()

        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            startAuthorized(request, completion: completion)
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                guard let self else { return }
                if granted, let current = self.config.current(request.generation) {
                    self.startAuthorized(current, completion: completion)
                } else if self.config.current(request.generation) == nil {
                    completion.reject(DetectorCameraError.stale.localizedDescription)
                } else {
                    self.onMain { self.cameraView?.stopForPermission() }
                    self.emitPermissionDeniedOnce()
                    completion.resolve(["modelReady": false])
                }
            }
        case .denied, .restricted:
            onMain { [weak self] in self?.cameraView?.stopForPermission() }
            emitPermissionDeniedOnce()
            completion.resolve(["modelReady": false])
        @unknown default:
            completion.reject("無法確認相機權限")
        }
    }

    @objc public func downloadModel(_ call: CAPPluginCall) {
        let completion = CallOnce(call)
        guard let request = config.current() else {
            completion.reject("請先啟動辨識器")
            return
        }
        guard downloads.begin() else {
            completion.reject(ModelStoreError.busy.localizedDescription)
            return
        }
        emitState("downloading")

        do {
            try modelStore.download(
                from: request.config.modelURL,
                filename: request.config.modelFilename,
                labels: request.config.labels,
                progress: { [weak self] received, total in
                    self?.onMain {
                        self?.notifyListeners("downloadProgress", data: [
                            "received": Double(received),
                            "total": Double(total),
                            "percent": Double(received) * 100 / Double(total),
                        ])
                    }
                },
                completion: { [weak self] result in
                    guard let self else { return }
                    switch result {
                    case let .failure(error):
                        self.downloads.end()
                        self.rejectIfCurrent(completion, generation: request.generation, error: error)
                    case let .success(url):
                        guard self.config.current(request.generation) != nil else {
                            self.downloads.end()
                            completion.reject(DetectorCameraError.stale.localizedDescription)
                            return
                        }
                        self.installModel(at: url, request: request) { installResult in
                            self.downloads.end()
                            switch installResult {
                            case .success:
                                self.emitState("model-ready")
                                completion.resolve()
                            case let .failure(error):
                                self.rejectIfCurrent(completion, generation: request.generation, error: error)
                            }
                        }
                    }
                }
            )
        } catch {
            downloads.end()
            rejectIfCurrent(completion, generation: request.generation, error: error)
        }
    }

    @objc public func setThreshold(_ call: CAPPluginCall) {
        let completion = CallOnce(call)
        guard let value = call.getFloat("value"), value.isFinite, (0.05...0.90).contains(value) else {
            completion.reject("信心度必須介於 0.05 與 0.90")
            return
        }
        guard let request = config.setThreshold(value), let cameraView else {
            completion.reject("請先啟動辨識器")
            return
        }
        cameraView.setThreshold(
            value,
            generation: request.generation,
            isCurrent: { [weak self] in self?.config.current($0) != nil }
        ) { result in
            switch result {
            case .success: completion.resolve()
            case let .failure(error): completion.reject(error.localizedDescription, error: error)
            }
        }
    }

    @objc public func openSettings(_ call: CAPPluginCall) {
        let completion = CallOnce(call)
        guard let url = URL(string: UIApplication.openSettingsURLString) else {
            completion.reject("無法開啟 App 設定")
            return
        }
        onMain {
            UIApplication.shared.open(url, options: [:]) { opened in
                if opened { completion.resolve() } else { completion.reject("無法開啟 App 設定") }
            }
        }
    }

    private func startAuthorized(_ request: DetectorConfigSnapshot, completion: CallOnce) {
        resetPermissionDenied()
        onMain { [weak self] in
            self?.cameraView?.startCamera()
            self?.emitState("camera-ready")
        }
        loadExistingModel(request: request) { [weak self] result in
            guard let self else { return }
            switch result {
            case let .success(ready):
                self.emitState(ready ? "model-ready" : "model-missing")
                completion.resolve(["modelReady": ready])
            case let .failure(error):
                self.rejectIfCurrent(completion, generation: request.generation, error: error)
            }
        }
    }

    private func loadExistingModel(
        request: DetectorConfigSnapshot,
        completion: @escaping (Result<Bool, Error>) -> Void
    ) {
        ioQueue.async { [weak self] in
            guard let self else { return }
            do {
                guard self.config.current(request.generation) != nil else { throw DetectorCameraError.stale }
                let url = try self.modelStore.modelURL(filename: request.config.modelFilename)
                guard FileManager.default.fileExists(atPath: url.path) else {
                    completion(.success(false))
                    return
                }
                let size = try FileManager.default.attributesOfItem(atPath: url.path)[.size] as? NSNumber
                try ModelDownloadPolicy.validateFileLength(size?.int64Value ?? -1)
                self.installModel(at: url, request: request) { result in
                    completion(result.map { true })
                }
            } catch {
                completion(.failure(error))
            }
        }
    }

    private func installModel(
        at url: URL,
        request: DetectorConfigSnapshot,
        completion: @escaping (Result<Void, Error>) -> Void
    ) {
        ioQueue.async { [weak self] in
            guard let self else { return }
            do {
                guard let latest = self.config.current(request.generation) else { throw DetectorCameraError.stale }
                let detector = try YoloDetector(
                    modelPath: url.path,
                    labels: latest.config.labels,
                    threshold: latest.config.threshold
                )
                guard let cameraView = self.cameraView else { throw DetectorCameraError.stopped }
                cameraView.install(
                    detector,
                    generation: request.generation,
                    currentThreshold: { [weak self] in self?.config.threshold($0) }
                ) { result in
                    switch result {
                    case .success where self.config.markInstalled(request.generation): completion(.success(()))
                    case .success: completion(.failure(DetectorCameraError.stale))
                    case let .failure(error): completion(.failure(error))
                    }
                }
            } catch {
                completion(.failure(error))
            }
        }
    }

    private func installCameraView() {
        guard cameraView == nil,
              let controller = bridge?.viewController,
              let webView = bridge?.webView else { return }

        let camera = DetectorCameraView(
            onError: { [weak self] in self?.emitState("error", message: $0) },
            onForeground: { [weak self] in self?.handleForeground() }
        )
        let container = UIView(frame: webView.frame)
        container.backgroundColor = .black
        controller.view = container
        camera.translatesAutoresizingMaskIntoConstraints = false
        webView.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(camera)
        container.addSubview(webView)
        NSLayoutConstraint.activate([
            camera.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            camera.trailingAnchor.constraint(equalTo: container.trailingAnchor),
            camera.topAnchor.constraint(equalTo: container.topAnchor),
            camera.bottomAnchor.constraint(equalTo: container.bottomAnchor),
            webView.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: container.trailingAnchor),
            webView.topAnchor.constraint(equalTo: container.topAnchor),
            webView.bottomAnchor.constraint(equalTo: container.bottomAnchor),
        ])
        webView.isOpaque = false
        webView.backgroundColor = .clear
        webView.scrollView.backgroundColor = .clear
        cameraView = camera
    }

    private func handleForeground() {
        guard let request = config.current() else { return }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            resetPermissionDenied()
            cameraView?.startCamera()
            emitState("camera-ready")
            guard !request.installed else { return }
            loadExistingModel(request: request) { [weak self] result in
                switch result {
                case let .success(ready): self?.emitState(ready ? "model-ready" : "model-missing")
                case let .failure(error): self?.emitState("error", message: error.localizedDescription)
                }
            }
        case .denied, .restricted:
            cameraView?.stopForPermission()
            emitPermissionDeniedOnce()
        case .notDetermined:
            cameraView?.stopForPermission()
        @unknown default:
            emitState("error", message: "無法確認相機權限")
        }
    }

    private func parseConfig(_ call: CAPPluginCall) throws -> DetectorStartConfig {
        guard let modelURLString = call.getString("modelUrl"),
              let modelURL = URL(string: modelURLString),
              modelURL.scheme?.lowercased() == "https" else { throw ModelStoreError.invalidURL }
        guard call.getString("modelFilename") == "project_11_onnx.onnx" else {
            throw ModelStoreError.invalidFilename
        }
        guard let labels = call.getArray("labels", String.self),
              labels.count == 80, labels.allSatisfy({ !$0.isEmpty }) else {
            throw YoloDetectorError.incompatibleModel("需要 80 個非空類別名稱")
        }
        guard let threshold = call.getFloat("threshold"),
              threshold.isFinite, (0.05...0.90).contains(threshold) else {
            throw NSError(domain: jsName, code: 1, userInfo: [
                NSLocalizedDescriptionKey: "信心度必須介於 0.05 與 0.90",
            ])
        }
        return DetectorStartConfig(
            modelURL: modelURL,
            modelFilename: "project_11_onnx.onnx",
            labels: labels,
            threshold: threshold
        )
    }

    private func rejectIfCurrent(_ call: CallOnce, generation: Int, error: Error) {
        if config.current(generation) == nil {
            call.reject(DetectorCameraError.stale.localizedDescription)
            return
        }
        emitState("error", message: error.localizedDescription)
        call.reject(error.localizedDescription, error: error)
    }

    private func emitPermissionDeniedOnce() {
        permissionLock.lock()
        let shouldEmit = !permissionDeniedReported
        permissionDeniedReported = true
        permissionLock.unlock()
        if shouldEmit { emitState("permission-denied", message: "需要相機權限才能即時辨識") }
    }

    private func resetPermissionDenied() {
        permissionLock.lock()
        permissionDeniedReported = false
        permissionLock.unlock()
    }

    private func emitState(_ state: String, message: String? = nil) {
        onMain { [weak self] in
            var data: [String: Any] = ["state": state]
            if let message { data["message"] = message }
            self?.notifyListeners("state", data: data)
        }
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread { work() } else { DispatchQueue.main.async(execute: work) }
    }
}

@objc(NatureBridgeViewController)
final class NatureBridgeViewController: CAPBridgeViewController {
    override func capacitorDidLoad() {
        super.capacitorDidLoad()
        bridge?.registerPluginInstance(NatureDetectorPlugin())
    }
}
