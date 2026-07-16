import UIKit

final class DetectorOverlayView: UIView {
    private var detections: [Detection] = []
    private var labels: [String] = []
    private var sourceSize = CGSize.zero

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        isUserInteractionEnabled = false
        contentMode = .redraw
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func show(_ detections: [Detection], labels: [String], sourceSize: CGSize) {
        dispatchPrecondition(condition: .onQueue(.main))
        self.detections = detections
        self.labels = labels
        self.sourceSize = sourceSize
        setNeedsDisplay()
    }

    func clear() {
        dispatchPrecondition(condition: .onQueue(.main))
        detections.removeAll()
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        guard sourceSize.width > 0, sourceSize.height > 0,
              let context = UIGraphicsGetCurrentContext() else { return }

        let scale = max(bounds.width / sourceSize.width, bounds.height / sourceSize.height)
        let drawnWidth = sourceSize.width * scale
        let drawnHeight = sourceSize.height * scale
        let offsetX = (bounds.width - drawnWidth) / 2
        let offsetY = (bounds.height - drawnHeight) / 2
        context.setLineWidth(3)
        context.setStrokeColor(UIColor.systemRed.cgColor)

        for detection in detections where labels.indices.contains(detection.classIndex) {
            let box = CGRect(
                x: offsetX + CGFloat(detection.left) * drawnWidth,
                y: offsetY + CGFloat(detection.top) * drawnHeight,
                width: CGFloat(detection.right - detection.left) * drawnWidth,
                height: CGFloat(detection.bottom - detection.top) * drawnHeight
            )
            context.stroke(box)

            let text = formatDetectionLabel(
                name: labels[detection.classIndex],
                confidence: detection.confidence
            )
            let attributes: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 15, weight: .semibold),
                .foregroundColor: UIColor.white,
            ]
            let textSize = text.size(withAttributes: attributes)
            let label = CGRect(
                x: max(box.minX, 0),
                y: max(box.minY - textSize.height - 8, 0),
                width: textSize.width + 12,
                height: textSize.height + 6
            )
            UIColor.systemRed.setFill()
            UIBezierPath(roundedRect: label, cornerRadius: 4).fill()
            text.draw(at: CGPoint(x: label.minX + 6, y: label.minY + 3), withAttributes: attributes)
        }
    }
}
