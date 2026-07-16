import Foundation

struct Detection: Equatable {
    let left: Float
    let top: Float
    let right: Float
    let bottom: Float
    let classIndex: Int
    let confidence: Float
}
