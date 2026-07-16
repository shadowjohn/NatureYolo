import Foundation

@main
struct Task6GenerationCheck {
    static func main() {
        let labels = Array(repeating: "類別", count: 80)
        let state = DetectorConfigState()
        let first = state.begin(DetectorStartConfig(
            modelURL: URL(string: phaseAModelURL)!,
            modelFilename: "project_11_onnx.onnx",
            labels: labels,
            threshold: 0.25
        ))
        let second = state.begin(DetectorStartConfig(
            modelURL: URL(string: phaseAModelURL)!,
            modelFilename: "project_11_onnx.onnx",
            labels: labels,
            threshold: 0.50
        ))

        precondition(!state.isCurrent(first.generation))
        precondition(state.isCurrent(second.generation))
        var delivered = 0
        precondition(!state.deliverIfCurrent(first.generation) { delivered += 1 })
        precondition(state.deliverIfCurrent(second.generation) { delivered += 1 })
        precondition(delivered == 1)
        precondition(!state.deliverIfCurrent(first.generation) { delivered += 1 })
        precondition(delivered == 1)
        precondition(!state.markInstalled(first.generation))
        precondition(state.markInstalled(second.generation))
        precondition(state.threshold(second.generation) == 0.50)
        print("Task 6 generation self-check passed")
    }
}
