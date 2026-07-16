import Foundation

enum YoloPostprocessor {
    static func parse(
        output: [[Float]],
        threshold: Float,
        iouThreshold: Float,
        geometry: LetterboxGeometry? = nil
    ) -> [Detection] {
        precondition(output.count >= 5)
        let candidateCount = output[0].count
        precondition(output.allSatisfy { $0.count == candidateCount })

        var detections: [Detection] = []
        for candidate in 0..<candidateCount {
            let x = output[0][candidate]
            let y = output[1][candidate]
            let width = output[2][candidate]
            let height = output[3][candidate]
            guard x.isFinite, y.isFinite, width.isFinite, height.isFinite, width > 0, height > 0 else { continue }

            var classIndex = 0
            var confidence = output[4][candidate]
            for nextClass in 1..<(output.count - 4) where output[nextClass + 4][candidate] > confidence {
                confidence = output[nextClass + 4][candidate]
                classIndex = nextClass
            }
            guard confidence.isFinite, confidence >= threshold else { continue }

            let left = min(max(x - width / 2, 0), 1)
            let top = min(max(y - height / 2, 0), 1)
            let right = min(max(x + width / 2, 0), 1)
            let bottom = min(max(y + height / 2, 0), 1)
            guard left < right, top < bottom else { continue }
            let detection = Detection(
                left: left,
                top: top,
                right: right,
                bottom: bottom,
                classIndex: classIndex,
                confidence: confidence
            )
            if let geometry = geometry {
                if let restored = geometry.restore(detection) { detections.append(restored) }
            } else {
                detections.append(detection)
            }
        }

        var kept: [Detection] = []
        // ponytail: O(n²) NMS matches Android and is fine above threshold; replace only if profiling proves it hot.
        for detection in detections.sorted(by: { $0.confidence > $1.confidence }) {
            if !kept.contains(where: { $0.classIndex == detection.classIndex && iou($0, detection) >= iouThreshold }) {
                kept.append(detection)
            }
        }
        return kept
    }

    private static func iou(_ a: Detection, _ b: Detection) -> Float {
        let intersectionWidth = max(min(a.right, b.right) - max(a.left, b.left), 0)
        let intersectionHeight = max(min(a.bottom, b.bottom) - max(a.top, b.top), 0)
        let intersection = intersectionWidth * intersectionHeight
        let union = (a.right - a.left) * (a.bottom - a.top) +
            (b.right - b.left) * (b.bottom - b.top) - intersection
        return union > 0 ? intersection / union : 0
    }
}
