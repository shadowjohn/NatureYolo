import Foundation

enum ModelDownloadPolicy {
    static let expectedLength: Int64 = 10_788_809

    static func validateResponse(statusCode: Int, contentLength: Int64) throws {
        guard statusCode == 200 else { throw ModelStoreError.httpStatus(statusCode) }
        guard contentLength == expectedLength else { throw ModelStoreError.invalidLength(contentLength) }
    }

    static func validateFileLength(_ length: Int64) throws {
        guard length == expectedLength else { throw ModelStoreError.invalidLength(length) }
    }
}

enum ModelStoreError: LocalizedError {
    case busy
    case invalidURL
    case httpStatus(Int)
    case invalidLength(Int64)
    case invalidFilename
    case missingResponse

    var errorDescription: String? {
        switch self {
        case .busy: return "模型正在下載中"
        case .invalidURL: return "模型網址必須使用 HTTPS"
        case let .httpStatus(status): return "下載失敗：HTTP \(status)"
        case let .invalidLength(length): return "模型檔案大小不符：收到 \(length) bytes"
        case .invalidFilename: return "模型檔名無效"
        case .missingResponse: return "下載回應無效"
        }
    }
}

final class TaskOwnership<State> {
    private let lock = NSLock()
    private var active: State?

    func begin(_ create: () -> State) -> State? {
        lock.lock()
        defer { lock.unlock() }
        guard active == nil else { return nil }
        let next = create()
        active = next
        return next
    }

    func snapshot(where matches: (State) -> Bool) -> State? {
        lock.lock()
        defer { lock.unlock() }
        guard let active, matches(active) else { return nil }
        return active
    }

    func commitIfActive(
        where matches: (State) -> Bool,
        _ commit: (State) throws -> Void
    ) rethrows -> State? {
        lock.lock()
        guard let active, matches(active) else {
            lock.unlock()
            return nil
        }
        do {
            try commit(active)
            self.active = nil
            lock.unlock()
            return active
        } catch {
            lock.unlock()
            throw error
        }
    }

    func cancel() -> State? {
        lock.lock()
        defer { lock.unlock() }
        let cancelled = active
        active = nil
        return cancelled
    }
}

#if canImport(UIKit)
final class ModelStore: NSObject, URLSessionDownloadDelegate {
    typealias Progress = (_ received: Int64, _ total: Int64) -> Void
    typealias Completion = (Result<URL, Error>) -> Void

    private struct Download {
        let session: URLSession
        let task: URLSessionDownloadTask
        let partURL: URL
        let finalURL: URL
        let labels: [String]
        let progress: Progress
        let completion: Completion
    }

    private let fileManager = FileManager.default
    private let ownership = TaskOwnership<Download>()

    deinit {
        cancel()
    }

    func modelURL(filename: String) throws -> URL {
        guard !filename.isEmpty,
              filename != ".", filename != "..",
              URL(fileURLWithPath: filename).lastPathComponent == filename,
              !filename.contains("/") && !filename.contains("\\") else {
            throw ModelStoreError.invalidFilename
        }
        let root = try fileManager.url(
            for: .applicationSupportDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: true
        ).appendingPathComponent("models", isDirectory: true)
        try fileManager.createDirectory(at: root, withIntermediateDirectories: true, attributes: nil)
        return root.appendingPathComponent(filename, isDirectory: false)
    }

    func download(
        from url: URL,
        filename: String,
        labels: [String],
        progress: @escaping Progress,
        completion: @escaping Completion
    ) throws {
        guard url.scheme?.lowercased() == "https" else { throw ModelStoreError.invalidURL }
        let finalURL = try modelURL(filename: filename)
        let partURL = finalURL.appendingPathExtension("part")

        guard let active = ownership.begin({
            let session = URLSession(configuration: .ephemeral, delegate: self, delegateQueue: nil)
            let task = session.downloadTask(with: url)
            let download = Download(
                session: session,
                task: task,
                partURL: partURL,
                finalURL: finalURL,
                labels: labels,
                progress: progress,
                completion: completion
            )
            try? fileManager.removeItem(at: partURL)
            return download
        }) else { throw ModelStoreError.busy }
        active.task.resume()
    }

    func cancel() {
        guard let active = ownership.cancel() else { return }
        active.task.cancel()
        try? fileManager.removeItem(at: active.partURL)
        active.session.invalidateAndCancel()
        active.completion(.failure(CancellationError()))
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        guard let active = activeDownload(for: downloadTask),
              totalBytesExpectedToWrite == ModelDownloadPolicy.expectedLength else { return }
        active.progress(totalBytesWritten, totalBytesExpectedToWrite)
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {
        guard let active = activeDownload(for: downloadTask) else { return }
        do {
            guard let response = downloadTask.response as? HTTPURLResponse,
                  response.url?.scheme?.lowercased() == "https" else {
                throw ModelStoreError.missingResponse
            }
            try ModelDownloadPolicy.validateResponse(
                statusCode: response.statusCode,
                contentLength: response.expectedContentLength
            )
            let size = try fileManager.attributesOfItem(atPath: location.path)[.size] as? NSNumber
            try ModelDownloadPolicy.validateFileLength(size?.int64Value ?? -1)
            let validator = try YoloDetector(modelPath: location.path, labels: active.labels)
            _ = validator.labels

            guard let committed = try ownership.commitIfActive(where: { $0.task === downloadTask }) { current in
                try? fileManager.removeItem(at: current.partURL)
                try fileManager.moveItem(at: location, to: current.partURL)
                if fileManager.fileExists(atPath: current.finalURL.path) {
                    _ = try fileManager.replaceItemAt(current.finalURL, withItemAt: current.partURL)
                } else {
                    try fileManager.moveItem(at: current.partURL, to: current.finalURL)
                }
            } else { return }
            complete(committed, result: .success(committed.finalURL))
        } catch {
            fail(downloadTask, error: error)
        }
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didCompleteWithError error: Error?
    ) {
        guard let error else { return }
        fail(task, error: error)
    }

    private func activeDownload(for task: URLSessionTask) -> Download? {
        ownership.snapshot { $0.task === task }
    }

    private func fail(_ task: URLSessionTask, error: Error) {
        guard let failed = ownership.commitIfActive(where: { $0.task === task }, { active in
            try? fileManager.removeItem(at: active.partURL)
        }) else { return }
        complete(failed, result: .failure(error))
    }

    private func complete(_ download: Download, result: Result<URL, Error>) {
        download.session.finishTasksAndInvalidate()
        download.completion(result)
    }
}
#endif
