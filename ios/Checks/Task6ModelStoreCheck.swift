import Foundation

@main
struct Task6ModelStoreCheck {
    static func main() throws {
        try ModelDownloadPolicy.validateResponse(statusCode: 200, contentLength: 10_788_809)
        try ModelDownloadPolicy.validateFileLength(10_788_809)
        expectFailure { try ModelDownloadPolicy.validateResponse(statusCode: 206, contentLength: 10_788_809) }
        expectFailure { try ModelDownloadPolicy.validateResponse(statusCode: 200, contentLength: -1) }
        expectFailure { try ModelDownloadPolicy.validateResponse(statusCode: 200, contentLength: 10) }
        expectFailure { try ModelDownloadPolicy.validateFileLength(10) }
        print("Task 6 ModelDownloadPolicy self-check passed")
    }

    private static func expectFailure(_ body: () throws -> Void) {
        do {
            try body()
            fatalError("Expected validation failure")
        } catch {
            // Expected.
        }
    }
}
