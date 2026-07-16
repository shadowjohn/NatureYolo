import Foundation

@main enum Check {
    static func main() {
        checkNormalizedModelOutput()
        checkOverlapAndThreshold()
        checkDifferentClassesRemain()
        checkInvalidBoxesAreDropped()
        checkLandscapeLetterbox()
        checkPortraitLetterboxAndPaddingDrop()
        assert(formatDetectionLabel(name: "鳥", confidence: 0.784) == "鳥 78%")
        print("YoloPostprocessorCheck PASS")
    }

    private static func checkNormalizedModelOutput() {
        let output: [[Float]] = [
            [0.49956313], [0.35524064], [0.99660760], [0.72931039], [0.49976134],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.count == 1)
        assert(abs(result[0].left - 0.001259) < 0.000001)
        assert(abs(result[0].top) < 0.000001)
        assert(abs(result[0].right - 0.997867) < 0.000001)
        assert(abs(result[0].bottom - 0.719896) < 0.000001)
    }

    private static func checkOverlapAndThreshold() {
        let output: [[Float]] = [
            [0.50, 0.503, 0.156], [0.50, 0.503, 0.156], [0.3125, 0.3125, 0.03125], [0.3125, 0.3125, 0.03125],
            [0.90, 0.80, 0.24], [0.10, 0.10, 0.10],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.count == 1)
        assert(abs(result[0].confidence - 0.90) < 0.001)
    }

    private static func checkDifferentClassesRemain() {
        let output: [[Float]] = [
            [0.50, 0.50], [0.50, 0.50], [0.3125, 0.3125], [0.3125, 0.3125],
            [0.90, 0.10], [0.10, 0.85],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.count == 2)
        assert(Set(result.map(\.classIndex)) == Set([0, 1]))
    }

    private static func checkInvalidBoxesAreDropped() {
        let output: [[Float]] = [
            [.nan, 1.1, 0.50], [0.50, 1.1, 0.50], [0.15625, 0, 0.125], [0.15625, 0.03125, -0.1],
            [0.90, 0.90, 0.90],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.isEmpty)
    }

    private static func checkLandscapeLetterbox() {
        let geometry = LetterboxGeometry(sourceWidth: 640, sourceHeight: 480)
        let output: [[Float]] = [[0.5], [0.5], [0.5], [0.375], [0.9]]
        let detection = YoloPostprocessor.parse(
            output: output, threshold: 0.25, iouThreshold: 0.45, geometry: geometry
        ).first!
        assert(geometry.contentWidth == 640 && geometry.contentHeight == 480 && geometry.padTop == 80)
        assert(abs(detection.left - 0.25) < 0.001 && abs(detection.top - 0.25) < 0.001)
        assert(abs(detection.right - 0.75) < 0.001 && abs(detection.bottom - 0.75) < 0.001)
    }

    private static func checkPortraitLetterboxAndPaddingDrop() {
        let geometry = LetterboxGeometry(sourceWidth: 480, sourceHeight: 640)
        let output: [[Float]] = [
            [0.5, 0.05], [0.5, 0.5], [0.375, 0.05], [0.5, 0.2], [0.9, 0.8],
        ]
        let result = YoloPostprocessor.parse(
            output: output, threshold: 0.25, iouThreshold: 0.45, geometry: geometry
        )
        assert(geometry.contentWidth == 480 && geometry.contentHeight == 640 && geometry.padLeft == 80)
        assert(result.count == 1)
        assert(abs(result[0].left - 0.25) < 0.001 && abs(result[0].top - 0.25) < 0.001)
        assert(abs(result[0].right - 0.75) < 0.001 && abs(result[0].bottom - 0.75) < 0.001)
    }
}
