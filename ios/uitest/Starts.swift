import XCTest

/// Opens the app again and again, and one of Apple's in between: how often does either come up black, with a window too small?
/// Not in the usual list; it takes forty minutes: TESTS=Starts.
final class Starts: Screen {
    func testManyStarts() {
        let apple = XCUIApplication(bundleIdentifier: "com.apple.Preferences"), end = Date().addingTimeInterval(40 * 60)
        var starts = 0, ours = 0, theirs = 0
        while Date() < end {
            starts += 1
            app.launch(); if odd(app) { ours += 1; note("ODD ours at start \(starts)"); if ours <= 3 { compare() } }
            apple.launch(); if odd(apple) { theirs += 1; note("ODD Apple's at start \(starts)"); shot("odd-apple-\(theirs)") }
        }
        let line = "TOUCH starts \(starts) of each; black and too small: ours \(ours), Apple's Settings \(theirs)"
        note(line); print(line)
    }
}
