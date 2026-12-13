import UIKit
import XCTest
@testable import GradeLab

@MainActor
final class SliderGestureTests: XCTestCase {
    private final class Pan: UIPanGestureRecognizer {
        var motion = CGPoint.zero
        var phase: UIGestureRecognizer.State = .possible
        override var state: UIGestureRecognizer.State {
            get { phase }
            set { phase = newValue }
        }
        override func translation(in view: UIView?) -> CGPoint { motion }
        override func location(in view: UIView?) -> CGPoint { motion }
    }

    func testVerticalAndDiagonalSwipesYieldToInspectorBeforeEditing() {
        let surface = SliderGestureSurface(onEditingChanged: { _ in XCTFail() },
                                           onMove: { _, _ in XCTFail() }, onReset: { XCTFail() })
        let handler = surface.makeCoordinator()
        let pan = Pan()
        for motion in [CGPoint(x: 1, y: 12), CGPoint(x: -3, y: -11), CGPoint(x: 8, y: -8)] {
            pan.motion = motion
            XCTAssertFalse(handler.gestureRecognizerShouldBegin(pan))
        }
    }

    func testHorizontalDragHasOneEditingIntervalEvenOnCancellation() {
        var events: [Bool] = []
        var positions: [CGFloat] = []
        var resets = 0
        let surface = SliderGestureSurface(onEditingChanged: { events.append($0) },
                                           onMove: { x, _ in positions.append(x) }, onReset: { resets += 1 })
        let handler = surface.makeCoordinator()
        let view = UIView(frame: CGRect(x: 0, y: 0, width: 300, height: 44))
        view.semanticContentAttribute = .forceLeftToRight
        let pan = Pan()
        view.addGestureRecognizer(pan)
        for end in [UIGestureRecognizer.State.ended, .cancelled] {
            pan.motion = CGPoint(x: 16, y: 2)
            XCTAssertTrue(handler.gestureRecognizerShouldBegin(pan))
            pan.phase = .began
            handler.gradeLabSliderPan(pan)
            pan.motion = CGPoint(x: 55, y: 70)
            pan.phase = .changed
            handler.gradeLabSliderPan(pan)
            pan.phase = end
            handler.gradeLabSliderPan(pan)
        }
        XCTAssertEqual(events, [true, false, true, false])
        XCTAssertEqual(positions, [16, 55, 16, 55])
        handler.gradeLabSliderReset()
        XCTAssertEqual(resets, 1)
    }
}
