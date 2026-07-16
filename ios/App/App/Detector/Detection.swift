import Foundation

struct Detection: Equatable {
    let left: Float
    let top: Float
    let right: Float
    let bottom: Float
    let classIndex: Int
    let confidence: Float
}

struct LetterboxGeometry {
    let sourceWidth: Int
    let sourceHeight: Int
    let inputSize: Int
    let contentWidth: Int
    let contentHeight: Int
    let padLeft: Int
    let padTop: Int

    init(sourceWidth: Int, sourceHeight: Int, inputSize: Int = 640) {
        precondition(sourceWidth > 0 && sourceHeight > 0 && inputSize > 0)
        let scale = min(Float(inputSize) / Float(sourceWidth), Float(inputSize) / Float(sourceHeight))
        self.sourceWidth = sourceWidth
        self.sourceHeight = sourceHeight
        self.inputSize = inputSize
        self.contentWidth = min(max(Int((Float(sourceWidth) * scale).rounded()), 1), inputSize)
        self.contentHeight = min(max(Int((Float(sourceHeight) * scale).rounded()), 1), inputSize)
        self.padLeft = (inputSize - contentWidth) / 2
        self.padTop = (inputSize - contentHeight) / 2
    }

    func restore(_ detection: Detection) -> Detection? {
        let left = min(max((detection.left * Float(inputSize) - Float(padLeft)) / Float(contentWidth), 0), 1)
        let top = min(max((detection.top * Float(inputSize) - Float(padTop)) / Float(contentHeight), 0), 1)
        let right = min(max((detection.right * Float(inputSize) - Float(padLeft)) / Float(contentWidth), 0), 1)
        let bottom = min(max((detection.bottom * Float(inputSize) - Float(padTop)) / Float(contentHeight), 0), 1)
        guard left < right, top < bottom else { return nil }
        return Detection(
            left: left,
            top: top,
            right: right,
            bottom: bottom,
            classIndex: detection.classIndex,
            confidence: detection.confidence
        )
    }
}

func formatDetectionLabel(name: String, confidence: Float) -> String {
    return "\(name) \(Int((confidence * 100).rounded()))%"
}
