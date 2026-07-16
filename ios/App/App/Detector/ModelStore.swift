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

#if canImport(UIKit)
final class ModelStore: NSObject, URLSessionDownloadDelegate {
    typealias Progress = (_ received: Int64, _ total: Int64) -> Void
    typealias Completion = (Result<URL, Error>) -> Void

    private struct Download {
        let taskIdentifier: Int
        let partURL: URL
        let finalURL: URL
        let labels: [String]
        let progress: Progress
        let completion: Completion
    }

    private let fileManager = FileManager.default
    private let lock = NSLock()
    private var download: Download?
    private lazy var session = URLSession(configuration: .ephemeral, delegate: self, delegateQueue: nil)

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
        try? fileManager.removeItem(at: partURL)

        let task = session.downloadTask(with: url)
        lock.lock()
        guard download == nil else {
            lock.unlock()
            task.cancel()
            throw ModelStoreError.busy
        }
        download = Download(
            taskIdentifier: task.taskIdentifier,
            partURL: partURL,
            finalURL: finalURL,
            labels: labels,
            progress: progress,
            completion: completion
        )
        lock.unlock()
        task.resume()
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        guard let active = activeDownload(for: downloadTask.taskIdentifier),
              totalBytesExpectedToWrite == ModelDownloadPolicy.expectedLength else { return }
        active.progress(totalBytesWritten, totalBytesExpectedToWrite)
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {
        guard let active = activeDownload(for: downloadTask.taskIdentifier) else { return }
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

            try? fileManager.removeItem(at: active.partURL)
            try fileManager.moveItem(at: location, to: active.partURL)
            let validator = try YoloDetector(modelPath: active.partURL.path, labels: active.labels)
            _ = validator.labels

            if fileManager.fileExists(atPath: active.finalURL.path) {
                _ = try fileManager.replaceItemAt(active.finalURL, withItemAt: active.partURL)
            } else {
                try fileManager.moveItem(at: active.partURL, to: active.finalURL)
            }
            finish(taskIdentifier: downloadTask.taskIdentifier, result: .success(active.finalURL))
        } catch {
            try? fileManager.removeItem(at: active.partURL)
            finish(taskIdentifier: downloadTask.taskIdentifier, result: .failure(error))
        }
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didCompleteWithError error: Error?
    ) {
        guard let error else { return }
        if let active = activeDownload(for: task.taskIdentifier) {
            try? fileManager.removeItem(at: active.partURL)
        }
        finish(taskIdentifier: task.taskIdentifier, result: .failure(error))
    }

    private func activeDownload(for taskIdentifier: Int) -> Download? {
        lock.lock()
        defer { lock.unlock() }
        return download?.taskIdentifier == taskIdentifier ? download : nil
    }

    private func finish(taskIdentifier: Int, result: Result<URL, Error>) {
        lock.lock()
        guard download?.taskIdentifier == taskIdentifier else {
            lock.unlock()
            return
        }
        let completion = download?.completion
        download = nil
        lock.unlock()
        completion?(result)
    }
}
#endif
