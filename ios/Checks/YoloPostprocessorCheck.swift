import Foundation

@main enum Check {
    static func main() {
        checkOverlapAndThreshold()
        checkDifferentClassesRemain()
        checkInvalidBoxesAreDropped()
        print("YoloPostprocessorCheck PASS")
    }

    private static func checkOverlapAndThreshold() {
        let output: [[Float]] = [
            [320, 322, 100], [320, 322, 100], [200, 200, 20], [200, 200, 20],
            [0.90, 0.80, 0.24], [0.10, 0.10, 0.10],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.count == 1)
        assert(abs(result[0].confidence - 0.90) < 0.001)
    }

    private static func checkDifferentClassesRemain() {
        let output: [[Float]] = [
            [320, 320], [320, 320], [200, 200], [200, 200],
            [0.90, 0.10], [0.10, 0.85],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.count == 2)
        assert(Set(result.map(\.classIndex)) == Set([0, 1]))
    }

    private static func checkInvalidBoxesAreDropped() {
        let output: [[Float]] = [
            [.nan, 700, 320], [320, 700, 320], [100, 0, 80], [100, 20, -1],
            [0.90, 0.90, 0.90],
        ]
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.isEmpty)
    }
}
