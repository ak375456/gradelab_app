import XCTest
import UIKit
@testable import GradeLab

/// Drives the UIKit action with the positions a pan reports after crossing its
/// recognition threshold, rather than calling the editing model directly.
@MainActor
final class TimelineTrimGestureTests: XCTestCase {
    private final class Touch: UITouch {
        var point = CGPoint.zero
        override func location(in view: UIView?) -> CGPoint { point }
    }

    private final class Pan: UIPanGestureRecognizer {
        var phase: UIGestureRecognizer.State = .possible
        var point = CGPoint.zero
        var travel = CGPoint.zero
        override var state: UIGestureRecognizer.State {
            get { phase }
            set { phase = newValue }
        }
        override func location(in view: UIView?) -> CGPoint { point }
        override func translation(in view: UIView?) -> CGPoint { travel }
    }

    private final class Hold: UILongPressGestureRecognizer {
        var phase: UIGestureRecognizer.State = .possible
        var point = CGPoint.zero
        override var state: UIGestureRecognizer.State {
            get { phase }
            set { phase = newValue }
        }
        override func location(in view: UIView?) -> CGPoint { point }
    }

    private final class Pinch: UIPinchGestureRecognizer {
        var phase: UIGestureRecognizer.State = .possible
        var magnification: CGFloat = 1
        override var state: UIGestureRecognizer.State {
            get { phase }
            set { phase = newValue }
        }
        override var scale: CGFloat {
            get { magnification }
            set { magnification = newValue }
        }
    }

    private func fixture(time: Double = 0, onVideoLayer: Bool = false) throws -> (TimelineCanvas, EditorViewModel, UUID) {
        var project = VideoProject(sourceURL: URL(fileURLWithPath: "/tmp/handle-recovery.mov"),
            displayName: "Handle recovery", metadata: makeVideoMetadata(durationSeconds: 12))
        let original = try XCTUnwrap(project.timeline.firstVideoClip).id
        if onVideoLayer {
            try TimelineEditing.moveToVideoLayer(original, destinationTrackID: nil, at: .zero, in: &project)
        }
        let retained = try TimelineEditing.split(original, at: .seconds(3), in: &project)
        try TimelineEditing.deleteClosingGaps(original, in: &project)
        if onVideoLayer { try TimelineEditing.insertMove(retained, to: .zero, in: &project) }
        let model = try EditorViewModel(project: project)
        let canvas = TimelineCanvas(frame: CGRect(x: 0, y: 0, width: 390, height: 130))
        canvas.clips = project.timeline.items.compactMap(TimelineDisplayClip.init)
        canvas.tracks = project.timeline.tracks
        canvas.assets = project.assets
        canvas.selectedID = retained
        canvas.selectedIDs = [retained]
        canvas.isSnappingEnabled = false
        canvas.minimumDuration = 1 / 30
        canvas.onEdit = model.editTiming
        canvas.layoutIfNeeded()
        canvas.update(time: time)
        return (canvas, model, retained)
    }

    private func send(_ phase: UIGestureRecognizer.State, translation: CGFloat,
                      from origin: CGPoint, pan: Pan, canvas: TimelineCanvas) {
        if phase == .began {
            let touch = Touch()
            touch.point = origin
            let scroll = canvas.subviews.compactMap { $0 as? UIScrollView }.first!
            let trimPan = scroll.gestureRecognizers!.compactMap { $0 as? UIPanGestureRecognizer }
                .first { $0 !== scroll.panGestureRecognizer }!
            let accepted = canvas.gestureRecognizer(trimPan, shouldReceive: touch)
            XCTAssertEqual(canvas.gestureRecognizerShouldBegin(trimPan), accepted)
        }
        pan.phase = phase
        pan.travel = CGPoint(x: translation, y: 0)
        pan.point = CGPoint(x: origin.x + translation, y: origin.y)
        canvas.perform(NSSelectorFromString("edited:"), with: pan)
    }

    func testPinchChangesZoomAroundPlayheadWithoutSeekingOrEditing() throws {
        let (canvas, model, _) = try fixture(time: 2)
        let before = model.project.timeline
        canvas.isSnappingEnabled = true
        let scroll = try XCTUnwrap(canvas.subviews.compactMap { $0 as? UIScrollView }.first)
        let beforeOffset = scroll.contentOffset.x
        let beforeWidth = scroll.contentSize.width - canvas.bounds.width
        var reportedZoom: [Double] = []
        canvas.onZoomChange = { reportedZoom.append($0) }
        canvas.onBeginSeek = { XCTFail("Pinching should not start a seek") }
        canvas.onSeek = { _ in XCTFail("Pinching should not move the playhead") }
        canvas.onEndSeek = { _ in XCTFail("Pinching should not finish a seek") }

        let pinch = Pinch()
        let action = NSSelectorFromString("gradeLabTimelinePinched:")
        pinch.phase = .began
        pinch.scale = 1.25
        canvas.perform(action, with: pinch)
        canvas.applyExternalZoom(24)
        pinch.phase = .changed
        pinch.scale = 1.6
        canvas.perform(action, with: pinch)
        XCTAssertEqual(scroll.contentOffset.x, 2 * beforeOffset, accuracy: 0.001)
        XCTAssertEqual(scroll.contentSize.width - canvas.bounds.width, 2 * beforeWidth, accuracy: 0.001)
        XCTAssertTrue(reportedZoom.isEmpty)

        pinch.phase = .ended
        canvas.perform(action, with: pinch)
        XCTAssertEqual(reportedZoom, [96])
        XCTAssertTrue(scroll.panGestureRecognizer.isEnabled)
        XCTAssertEqual(model.project.timeline, before)
        XCTAssertTrue(model.history.undoEntries.isEmpty)
    }

    private func titleGroup(width: CGFloat) throws -> (TimelineCanvas, EditorViewModel, [UUID], UUID) {
        let project = VideoProject(sourceURL: URL(fileURLWithPath: "/tmp/title-group.mov"),
            displayName: "Title group", metadata: makeVideoMetadata(durationSeconds: 14))
        let video = try XCTUnwrap(project.timeline.firstVideoClip).id
        let model = try EditorViewModel(project: project)
        model.suspendPreviewForExport()
        let titles = try [0.5, 1.5, 2.5].map { start in
            model.addText()
            let id = try XCTUnwrap(model.selectedClipID)
            model.editTiming(id: id, operation: .move, seconds: start)
            model.editTiming(id: id, operation: .trimEnd, seconds: 3)
            return id
        }
        model.selectClip(id: video, seek: false)
        model.selectClips(Set(titles + [video]))
        let canvas = TimelineCanvas(frame: CGRect(x: 0, y: 0, width: width, height: 250))
        canvas.clips = model.project.timeline.items.compactMap(TimelineDisplayClip.init)
        canvas.tracks = model.project.timeline.tracks
        canvas.assets = model.project.assets
        canvas.selectedID = model.selectedClipID
        canvas.selectedIDs = model.selectedClipIDs
        canvas.minimumDuration = 1 / 30
        canvas.onDragSelect = { model.selectClip(id: $0, seek: false) }
        canvas.onEdit = model.editTiming
        canvas.onTrimMany = model.trimClips
        canvas.onMoveMany = model.moveOverlays
        canvas.layoutIfNeeded()
        canvas.applyExternalZoom(60)
        canvas.update(time: 1.5)
        return (canvas, model, titles, video)
    }

    func testShortTitleRightHandleExtendsAllSelectedTitlesWithVideoAlsoSelected() throws {
        for width: CGFloat in [390, 720] {
            let (canvas, model, titles, video) = try titleGroup(width: width)
            let before = model.project.timeline
            let pan = Pan()
            // The right handle of a half-second clip, within 22pt of its left edge too.
            let origin = CGPoint(x: width / 2 + (3 - 1.5) * 60 - 9, y: TimelineMetrics.rowsTop + 15)
            send(.began, translation: 11, from: origin, pan: pan, canvas: canvas)
            send(.ended, translation: 12, from: origin, pan: pan, canvas: canvas)

            XCTAssertNil(model.editError)
            for id in titles {
                let placement = try XCTUnwrap(model.project.timeline.item(id: id)).placement
                XCTAssertEqual(try placement.range.end, try .seconds(3.2))
                XCTAssertEqual(placement.timelineStart, before.item(id: id)?.placement.timelineStart)
            }
            XCTAssertEqual(model.project.timeline.item(id: video), before.item(id: video))
            XCTAssertEqual(model.selectedClipIDs, Set(titles + [video]))
            model.undo()
            XCTAssertEqual(model.project.timeline, before)
            XCTAssertEqual(model.selectedClipIDs, Set(titles + [video]))
        }
    }

    func testHoldingLockedClipOpensItsOptionsOnNarrowAndWideTimelines() async throws {
        for width: CGFloat in [320, 1024] {
            var project = VideoProject(sourceURL: URL(filePath: "/tmp/clip-lock.mov"),
                displayName: "Clip lock", metadata: makeVideoMetadata(durationSeconds: 12))
            let first = try XCTUnwrap(project.timeline.firstVideoClip).id
            let second = try TimelineEditing.split(first, at: .seconds(6), in: &project)
            let model = try EditorViewModel(project: project)
            model.suspendPreviewForExport()
            model.setClipLocked(true, id: second)
            XCTAssertEqual(model.selectedClipID, first)

            let canvas = TimelineCanvas(frame: CGRect(x: 0, y: 0, width: width, height: 140))
            canvas.clips = model.project.timeline.items.compactMap(TimelineDisplayClip.init)
            canvas.tracks = model.project.timeline.tracks
            canvas.selectedID = first
            canvas.selectedIDs = [first]
            canvas.layoutIfNeeded()
            canvas.update(time: 9)
            let scroll = try XCTUnwrap(canvas.subviews.compactMap { $0 as? UIScrollView }.first)
            let installedHold = try XCTUnwrap(scroll.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer }
                .first { $0.delegate === canvas })
            let touch = Touch()
            touch.point = CGPoint(x: width / 2, y: TimelineMetrics.rowsTop + 25)
            XCTAssertTrue(canvas.gestureRecognizer(installedHold, shouldReceive: touch))
            XCTAssertTrue(canvas.gestureRecognizerShouldBegin(installedHold))
            canvas.onEdit = { _, _, _ in XCTFail("A locked clip cannot be moved") }
            canvas.onSelectMany = { _ in XCTFail("A stationary hold should open options") }
            let opened = expectation(description: "Locked clip options on a \(width)-point timeline")
            canvas.onOptions = { id in
                XCTAssertEqual(id, second)
                model.selectClip(id: id, seek: false)
                opened.fulfill()
            }
            let hold = Hold()
            hold.point = touch.point
            hold.phase = .began
            canvas.perform(NSSelectorFromString("held:"), with: hold)
            await fulfillment(of: [opened], timeout: 2)
            hold.phase = .ended
            canvas.perform(NSSelectorFromString("held:"), with: hold)

            XCTAssertFalse(model.canEditSelection)
            model.setClipLocked(false, id: second)
            XCTAssertTrue(model.canEditSelection)
            XCTAssertEqual(model.history.undoEntries.count, 2)
            model.undo()
            XCTAssertFalse(model.canEditSelection)
            model.redo()
            XCTAssertTrue(model.canEditSelection)
        }
    }

    func testHoldingShortTitleMovesSelectedTitlesTogetherWithoutChangingSelection() throws {
        let width: CGFloat = 720
        let (canvas, model, titles, video) = try titleGroup(width: width)
        canvas.isSnappingEnabled = false
        let before = model.project.timeline
        let origin = CGPoint(x: width / 2 + (2.75 - 1.5) * 60, y: TimelineMetrics.rowsTop + 15)
        let scroll = try XCTUnwrap(canvas.subviews.compactMap { $0 as? UIScrollView }.first)
        let installedHold = try XCTUnwrap(scroll.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer }
            .first { $0.delegate === canvas })
        let touch = Touch()
        touch.point = origin
        XCTAssertTrue(canvas.gestureRecognizer(installedHold, shouldReceive: touch), "The short clip body remains draggable")
        XCTAssertTrue(canvas.gestureRecognizerShouldBegin(installedHold))

        let hold = Hold()
        hold.phase = .began
        // A little drift reaches the trim area while the long press recognizes.
        hold.point = CGPoint(x: origin.x + 7, y: origin.y)
        canvas.perform(NSSelectorFromString("held:"), with: hold)
        XCTAssertEqual(model.selectedClipIDs, Set(titles + [video]))
        hold.phase = .changed
        // The earliest title can move only half a second before it reaches zero.
        hold.point.x -= 60
        canvas.perform(NSSelectorFromString("held:"), with: hold)
        XCTAssertEqual(model.project.timeline, before, "The drag commits on release")
        hold.phase = .ended
        canvas.perform(NSSelectorFromString("held:"), with: hold)

        XCTAssertNil(model.editError)
        for id in titles {
            let old = try XCTUnwrap(before.item(id: id)).placement
            let moved = try XCTUnwrap(model.project.timeline.item(id: id)).placement
            XCTAssertEqual(moved.timelineStart, try old.timelineStart.subtracting(.seconds(0.5)))
            XCTAssertEqual(moved.duration, old.duration)
            XCTAssertEqual(moved.trackID, old.trackID)
        }
        XCTAssertEqual(model.project.timeline.item(id: video), before.item(id: video))
        XCTAssertEqual(model.selectedClipIDs, Set(titles + [video]))
        model.undo()
        XCTAssertEqual(model.project.timeline, before)
        XCTAssertEqual(model.selectedClipIDs, Set(titles + [video]))
    }

    func testLeftwardGrabUsesTouchDownBeforePanRecognitionMovement() throws {
        let (canvas, model, retained) = try fixture()
        let pan = Pan()
        // A valid grab 16pt left of the edge is 28pt away by .began.
        let origin = CGPoint(x: 195 - 16, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -12, from: origin, pan: pan, canvas: canvas)
        send(.changed, translation: -96, from: origin, pan: pan, canvas: canvas)
        send(.ended, translation: -96, from: origin, pan: pan, canvas: canvas)
        XCTAssertNil(model.editError)
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.sourceRange.start, try .seconds(1))
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.placement.timelineStart, .zero)
    }

    func testVideoLayerLeftHandleRestoresAllDeletedZeroToThreeSecondsAtZero() throws {
        let (canvas, model, retained) = try fixture(onVideoLayer: true)
        let before = model.project.timeline
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.placement.timelineStart, .zero)
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.sourceRange.start, try .seconds(3))
        let pan = Pan()
        let origin = CGPoint(x: 201, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -12, from: origin, pan: pan, canvas: canvas)
        send(.changed, translation: -144, from: origin, pan: pan, canvas: canvas)
        send(.ended, translation: -144, from: origin, pan: pan, canvas: canvas)
        XCTAssertNil(model.editError)
        let clip = try XCTUnwrap(model.project.timeline.videoClip(id: retained))
        XCTAssertEqual(clip.sourceRange.start, .zero)
        XCTAssertEqual(clip.sourceRange.duration, try .seconds(12))
        XCTAssertEqual(clip.placement.timelineStart, .zero)
        XCTAssertEqual(clip.placement.duration, try .seconds(12))
        let restored = model.project.timeline
        model.undo()
        XCTAssertEqual(model.project.timeline, before)
        model.redo()
        XCTAssertEqual(model.project.timeline, restored)
    }

    func testVisibleHeadCanBeGrabbedEvenWhenRecognitionCrossesIntoHeader() throws {
        let header = TimelineMetrics.headerWidth(for: 390)
        let time = (195 - header - 4) / 48
        let (canvas, model, retained) = try fixture(time: time)
        let pan = Pan()
        let origin = CGPoint(x: header + 8, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -12, from: origin, pan: pan, canvas: canvas)
        send(.changed, translation: -48, from: origin, pan: pan, canvas: canvas)
        send(.ended, translation: -48, from: origin, pan: pan, canvas: canvas)
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.sourceRange.start, try .seconds(2))
    }

    func testShortDragCommitsTravelEvenWithoutAChangedCallback() throws {
        let (canvas, model, retained) = try fixture()
        let pan = Pan()
        let origin = CGPoint(x: 195 + 6, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -16, from: origin, pan: pan, canvas: canvas)
        send(.ended, translation: -16, from: origin, pan: pan, canvas: canvas)
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.sourceRange.start, try .seconds(8 / 3))
    }

    func testDragStartingInClipBodyDoesNotBecomeAHandleGrab() throws {
        let (canvas, model, _) = try fixture()
        let before = model.project.timeline
        let pan = Pan()
        let origin = CGPoint(x: 300, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -105, from: origin, pan: pan, canvas: canvas)
        send(.changed, translation: -153, from: origin, pan: pan, canvas: canvas)
        send(.ended, translation: -153, from: origin, pan: pan, canvas: canvas)
        XCTAssertEqual(model.project.timeline, before)
    }

    func testSlowHandleGrabCannotBecomeAWholeClipMove() throws {
        let (canvas, _, _) = try fixture()
        let scroll = try XCTUnwrap(canvas.subviews.compactMap { $0 as? UIScrollView }.first)
        let hold = try XCTUnwrap(scroll.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer }
            .first { $0.delegate === canvas })
        let touch = Touch()
        touch.point = CGPoint(x: 201, y: TimelineMetrics.rowsTop + 30)
        XCTAssertFalse(canvas.gestureRecognizer(hold, shouldReceive: touch))
        touch.point.x = 300
        XCTAssertTrue(canvas.gestureRecognizer(hold, shouldReceive: touch))
    }

    func testRightHandleCanStillTrimAndRestoreTheTail() throws {
        let (canvas, model, retained) = try fixture()
        canvas.applyExternalZoom(12)
        let pan = Pan()
        let origin = CGPoint(x: 195 + 9 * 12 - 6, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -6, from: origin, pan: pan, canvas: canvas)
        send(.ended, translation: -12, from: origin, pan: pan, canvas: canvas)
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.placement.duration, try .seconds(8))

        canvas.clips = model.project.timeline.items.compactMap(TimelineDisplayClip.init)
        let trimmedEdge = CGPoint(x: 195 + 8 * 12 - 6, y: origin.y)
        send(.began, translation: 6, from: trimmedEdge, pan: pan, canvas: canvas)
        send(.ended, translation: 12, from: trimmedEdge, pan: pan, canvas: canvas)
        XCTAssertNil(model.editError)
        XCTAssertEqual(model.project.timeline.videoClip(id: retained)?.placement.duration, try .seconds(9))
    }

    func testHeadHandleVisiblyFollowsTheFingerDuringRecovery() throws {
        let (canvas, _, _) = try fixture()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        func snapshot() -> UIImage {
            UIGraphicsImageRenderer(size: canvas.bounds.size, format: format).image { _ in
                canvas.draw(canvas.bounds)
            }
        }
        func pixel(_ image: UIImage, x: Int, y: Int) throws -> [UInt8] {
            let cgImage = try XCTUnwrap(image.cgImage)
            let data = try XCTUnwrap(cgImage.dataProvider?.data)
            let bytes = try XCTUnwrap(CFDataGetBytePtr(data))
            let offset = y * cgImage.bytesPerRow + x * cgImage.bitsPerPixel / 8
            return Array(UnsafeBufferPointer(start: bytes + offset, count: cgImage.bitsPerPixel / 8))
        }
        let before = snapshot()
        let pan = Pan()
        let origin = CGPoint(x: 201, y: TimelineMetrics.rowsTop + 30)
        send(.began, translation: -12, from: origin, pan: pan, canvas: canvas)
        send(.changed, translation: -24, from: origin, pan: pan, canvas: canvas)
        let during = snapshot()
        let handleColor = try pixel(before, x: 205, y: 53)
        XCTAssertEqual(try pixel(during, x: 181, y: 53), handleColor)
        XCTAssertNotEqual(try pixel(during, x: 205, y: 53), handleColor)
        for (name, image) in [("Before recovering head", before), ("Dragging head left", during)] {
            let attachment = XCTAttachment(image: image)
            attachment.name = name
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        send(.cancelled, translation: -24, from: origin, pan: pan, canvas: canvas)
    }
}
