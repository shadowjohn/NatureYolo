import CoreVideo
import Foundation

enum YoloDetectorError: LocalizedError {
    case incompatibleModel(String)
    case invalidPixelBuffer

    var errorDescription: String? {
        switch self {
        case let .incompatibleModel(reason): return "不相容的辨識模型：\(reason)"
        case .invalidPixelBuffer: return "相機畫面必須是 BGRA 格式"
        }
    }
}

final class YoloDetector {
    private static let inputName = "images"
    private static let outputName = "output0"
    private static let inputSize = 640
    private static let inputFloatCount = 3 * inputSize * inputSize
    private static let inputShape: [NSNumber] = [1, 3, 640, 640]
    private static let outputShape: [NSNumber] = [1, 84, 8400]
    private static let outputChannels = 84
    private static let candidateCount = 8400
    private static let iouThreshold: Float = 0.45
    private static let padValue = Float(114) / 255

    let labels: [String]

    private let environment: ORTEnv
    private let session: ORTSession
    private let inputData: NSMutableData
    private let lock = NSLock()
    private var confidenceThreshold: Float

    init(modelPath: String, labels: [String], threshold: Float = 0.25) throws {
        guard labels.count == 80 else {
            throw YoloDetectorError.incompatibleModel("需要 80 個類別名稱")
        }

        let environment = try ORTEnv(loggingLevel: .warning)
        let options = try ORTSessionOptions()
        let session = try ORTSession(env: environment, modelPath: modelPath, sessionOptions: options)
        guard try session.inputNames() == [Self.inputName], try session.outputNames() == [Self.outputName] else {
            throw YoloDetectorError.incompatibleModel("需要 images 輸入與 output0 輸出")
        }
        let inputData = NSMutableData(
            length: Self.inputFloatCount * MemoryLayout<Float>.size
        )!
        _ = try Self.run(session: session, inputData: inputData)

        self.labels = labels
        self.environment = environment
        self.session = session
        self.inputData = inputData
        self.confidenceThreshold = threshold
    }

    func setThreshold(_ threshold: Float) {
        lock.lock()
        defer { lock.unlock() }
        confidenceThreshold = threshold
    }

    func detect(pixelBuffer: CVPixelBuffer) throws -> [Detection] {
        // ponytail: the camera uses one inference queue; this lock only prevents bridge/slider races on shared state.
        lock.lock()
        defer { lock.unlock() }

        let geometry = try fillInput(from: pixelBuffer)
        let outputValue = try Self.run(session: session, inputData: inputData)
        let output: [[Float]] = try withExtendedLifetime(outputValue) {
            let outputData = try outputValue.tensorData()
            let floats = outputData.bytes.assumingMemoryBound(to: Float.self)
            return (0..<Self.outputChannels).map { channel in
                Array(UnsafeBufferPointer(
                    start: floats.advanced(by: channel * Self.candidateCount),
                    count: Self.candidateCount
                ))
            }
        }
        return YoloPostprocessor.parse(
            output: output,
            threshold: confidenceThreshold,
            iouThreshold: Self.iouThreshold,
            geometry: geometry
        )
    }

    private static func run(session: ORTSession, inputData: NSMutableData) throws -> ORTValue {
        let inputValue = try ORTValue(
            tensorData: inputData,
            elementType: .float,
            shape: inputShape
        )
        let outputs = try session.run(
            withInputs: [inputName: inputValue],
            outputNames: Set([outputName]),
            runOptions: nil
        )
        guard let outputValue = outputs[outputName] else {
            throw YoloDetectorError.incompatibleModel("缺少 output0")
        }
        let typeInfo = try outputValue.tensorTypeAndShapeInfo()
        guard typeInfo.elementType == .float, typeInfo.shape == outputShape else {
            throw YoloDetectorError.incompatibleModel("輸出必須是 Float [1,84,8400]")
        }
        let expectedByteCount = outputChannels * candidateCount * MemoryLayout<Float>.size
        guard try outputValue.tensorData().length == expectedByteCount else {
            throw YoloDetectorError.incompatibleModel("輸出資料長度錯誤")
        }
        return outputValue
    }

    private func fillInput(from pixelBuffer: CVPixelBuffer) throws -> LetterboxGeometry {
        guard CVPixelBufferGetPixelFormatType(pixelBuffer) == kCVPixelFormatType_32BGRA else {
            throw YoloDetectorError.invalidPixelBuffer
        }

        guard CVPixelBufferLockBaseAddress(pixelBuffer, .readOnly) == kCVReturnSuccess else {
            throw YoloDetectorError.invalidPixelBuffer
        }
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, .readOnly) }
        guard let baseAddress = CVPixelBufferGetBaseAddress(pixelBuffer) else {
            throw YoloDetectorError.invalidPixelBuffer
        }

        let sourceWidth = CVPixelBufferGetWidth(pixelBuffer)
        let sourceHeight = CVPixelBufferGetHeight(pixelBuffer)
        let geometry = LetterboxGeometry(sourceWidth: sourceWidth, sourceHeight: sourceHeight)
        let rowBytes = CVPixelBufferGetBytesPerRow(pixelBuffer)
        let bytes = baseAddress.assumingMemoryBound(to: UInt8.self)
        let inputFloats = inputData.mutableBytes.bindMemory(
            to: Float.self,
            capacity: Self.inputFloatCount
        )
        let planeSize = Self.inputSize * Self.inputSize
        for index in 0..<Self.inputFloatCount {
            inputFloats[index] = Self.padValue
        }

        // ponytail: nearest-neighbor resize is the Phase A ceiling; replace only if device profiling justifies vImage.
        for y in 0..<geometry.contentHeight {
            let sourceY = y * sourceHeight / geometry.contentHeight
            let row = bytes.advanced(by: sourceY * rowBytes)
            for x in 0..<geometry.contentWidth {
                let sourceX = x * sourceWidth / geometry.contentWidth
                let pixel = row.advanced(by: sourceX * 4)
                let destination = (y + geometry.padTop) * Self.inputSize + x + geometry.padLeft
                inputFloats[destination] = Float(pixel[2]) / 255
                inputFloats[planeSize + destination] = Float(pixel[1]) / 255
                inputFloats[2 * planeSize + destination] = Float(pixel[0]) / 255
            }
        }
        return geometry
    }
}
