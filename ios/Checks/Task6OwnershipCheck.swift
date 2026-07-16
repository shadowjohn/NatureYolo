import Foundation

private final class Token {
    let id: Int
    init(_ id: Int) { self.id = id }
}

@main
struct Task6OwnershipCheck {
    static func main() {
        let ownership = TaskOwnership<Token>()
        var callbacks = 0

        let cancelled = ownership.begin { Token(1) }!
        precondition(ownership.cancel() === cancelled)
        callbacks += 1
        let lateCommit = ownership.commitIfActive(where: { $0 === cancelled }) { _ in }
        precondition(lateCommit == nil)

        let committed = ownership.begin { Token(2) }!
        var fileCommitted = false
        let result = ownership.commitIfActive(where: { $0 === committed }) { _ in
            fileCommitted = true
        }
        precondition(result === committed)
        callbacks += 1
        precondition(fileCommitted)
        precondition(ownership.cancel() == nil)
        precondition(callbacks == 2)
        print("Task 6 ownership self-check passed")
    }
}
