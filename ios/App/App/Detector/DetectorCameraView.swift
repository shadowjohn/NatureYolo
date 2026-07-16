import AVFoundation
import UIKit

enum DetectorCameraError: LocalizedError {
    case unavailable
    case configuration
    case stale
    case stopped

    var errorDescription: String? {
        switch self {
        case .unavailable: return "找不到後置相機"
        case .configuration: return "相機無法完成設定"
        case .stale: return "辨識設定已更新"
        case .stopped: return "辨識器已停止"
        }
    }
}

final class DetectorCameraView: UIView, AVCaptureVideoDataOutputSampleBufferDelegate {
    private let session = AVCaptureSession()
    private let previewLayer: AVCaptureVideoPreviewLayer
    private let overlay = DetectorOverlayView(frame: .zero)
    private let sessionQueue = DispatchQueue(label: "tw.gis.natureapp.camera")
    private let inferenceQueue = DispatchQueue(label: "tw.gis.natureapp.inference")
    private var detector: YoloDetector?
    private var configured = false
    private var enabled = false
    private var stopped = false
    private var inferenceFailed = false
    private var cameraErrorReported = false
    private var observers: [NSObjectProtocol] = []
    private let onError: (String) -> Void
    private let onForeground: () -> Void

    init(onError: @escaping (String) -> Void, onForeground: @escaping () -> Void) {
        self.onError = onError
        self.onForeground = onForeground
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        super.init(frame: .zero)
        backgroundColor = .black
        previewLayer.videoGravity = .resizeAspectFill
        layer.addSublayer(previewLayer)
        addSubview(overlay)

        let center = NotificationCenter.default
        observers = [
            center.addObserver(
                forName: UIApplication.didEnterBackgroundNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in self?.pause() },
            center.addObserver(
                forName: UIApplication.willEnterForegroundNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in self?.onForeground() },
        ]
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        observers.forEach(NotificationCenter.default.removeObserver)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        previewLayer.frame = bounds
        overlay.frame = bounds
        if let connection = previewLayer.connection, connection.isVideoOrientationSupported {
            connection.videoOrientation = .portrait
        }
    }

    func startCamera() {
        dispatchPrecondition(condition: .onQueue(.main))
        enabled = true
        inferenceQueue.async { [weak self] in self?.inferenceFailed = false }
        sessionQueue.async { [weak self] in
            guard let self, !self.stopped, self.enabled else { return }
            do {
                if !self.configured { try self.configure() }
                if !self.session.isRunning { self.session.startRunning() }
                self.cameraErrorReported = false
            } catch {
                self.report(error)
            }
        }
    }

    func stopForPermission() {
        dispatchPrecondition(condition: .onQueue(.main))
        enabled = false
        overlay.clear()
        pause()
    }

    func clearDetector() {
        inferenceQueue.async { [weak self] in
            self?.detector = nil
            self?.inferenceFailed = false
            DispatchQueue.main.async { self?.overlay.clear() }
        }
    }

    func install(
        _ detector: YoloDetector,
        generation: Int,
        currentThreshold: @escaping (Int) -> Float?,
        completion: @escaping (Result<Void, Error>) -> Void
    ) {
        inferenceQueue.async { [weak self] in
            guard let self, !self.stopped else {
                DispatchQueue.main.async { completion(.failure(DetectorCameraError.stopped)) }
                return
            }
            guard let threshold = currentThreshold(generation) else {
                DispatchQueue.main.async { completion(.failure(DetectorCameraError.stale)) }
                return
            }
            detector.setThreshold(threshold)
            self.detector = detector
            self.inferenceFailed = false
            DispatchQueue.main.async { completion(.success(())) }
        }
    }

    func setThreshold(
        _ value: Float,
        generation: Int,
        isCurrent: @escaping (Int) -> Bool,
        completion: @escaping (Result<Void, Error>) -> Void
    ) {
        inferenceQueue.async { [weak self] in
            guard let self, !self.stopped else {
                DispatchQueue.main.async { completion(.failure(DetectorCameraError.stopped)) }
                return
            }
            guard isCurrent(generation) else {
                DispatchQueue.main.async { completion(.failure(DetectorCameraError.stale)) }
                return
            }
            self.detector?.setThreshold(value)
            DispatchQueue.main.async { completion(.success(())) }
        }
    }

    func shutdown() {
        dispatchPrecondition(condition: .onQueue(.main))
        guard !stopped else { return }
        stopped = true
        enabled = false
        observers.forEach(NotificationCenter.default.removeObserver)
        observers.removeAll()
        overlay.clear()
        sessionQueue.async { [session] in
            if session.isRunning { session.stopRunning() }
        }
        inferenceQueue.async { [weak self] in self?.detector = nil }
    }

    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        guard !inferenceFailed, let detector,
              let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        do {
            let detections = try detector.detect(pixelBuffer: pixelBuffer)
            let size = CGSize(
                width: CVPixelBufferGetWidth(pixelBuffer),
                height: CVPixelBufferGetHeight(pixelBuffer)
            )
            let labels = detector.labels
            DispatchQueue.main.async { [weak self] in self?.overlay.show(detections, labels: labels, sourceSize: size) }
        } catch {
            inferenceFailed = true
            DispatchQueue.main.async { [weak self] in
                self?.overlay.clear()
                self?.onError(error.localizedDescription)
            }
        }
    }

    private func configure() throws {
        guard let camera = AVCaptureDevice.default(
            .builtInWideAngleCamera,
            for: .video,
            position: .back
        ) else { throw DetectorCameraError.unavailable }

        let input = try AVCaptureDeviceInput(device: camera)
        let output = AVCaptureVideoDataOutput()
        output.alwaysDiscardsLateVideoFrames = true
        output.videoSettings = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
        ]
        output.setSampleBufferDelegate(self, queue: inferenceQueue)

        session.beginConfiguration()
        defer { session.commitConfiguration() }
        session.sessionPreset = .vga640x480
        guard session.canAddInput(input), session.canAddOutput(output) else {
            throw DetectorCameraError.configuration
        }
        session.addInput(input)
        session.addOutput(output)
        if let connection = output.connection(with: .video), connection.isVideoOrientationSupported {
            connection.videoOrientation = .portrait
        }
        configured = true
    }

    private func pause() {
        sessionQueue.async { [session] in
            if session.isRunning { session.stopRunning() }
        }
    }

    private func report(_ error: Error) {
        guard !cameraErrorReported else { return }
        cameraErrorReported = true
        DispatchQueue.main.async { [weak self] in
            self?.overlay.clear()
            self?.onError(error.localizedDescription)
        }
    }
}
