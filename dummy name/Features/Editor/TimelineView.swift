import SwiftUI
import UIKit

/// A vertical clip drag either lands on an existing row of the clip's own kind
/// or opens a new row at the indicated position. Track ordering itself remains
/// in the Layers sheet, so dragging a clip never unexpectedly moves its
/// neighbours.
///
/// Landing on an occupied row is normal, not a collision: a row holds a
/// sequence, so a second sound or title shares it with one already there as
/// long as the two never run at the same time.
enum TimelineLayerDropTarget: Equatable {
    case track(UUID)
    case newTrack(kind: TimelineTrack.Kind, index: Int)
}

/// The choices themselves live on the track, in the document. What each one
/// measures is a question about this screen, so it stays here.
extension TimelineTrackHeightChoice {
    /// Regular media rows are sized to hold a 16:9 filmstrip above a readable
    /// waveform lane; below that the row drops to a name strip.
    ///
    /// Deliberately tighter than the drawing would like. The timeline shares a
    /// phone screen with a picture, a transport, a tool panel and the mode bar,
    /// and a row that reads beautifully on its own is not worth pushing one of
    /// those off the bottom for.
    func points(for kind: TimelineTrack.Kind) -> CGFloat {
        switch self {
        case .compact: kind.usesOverlayTiming ? 24 : 26
        case .regular: kind.usesOverlayTiming ? 30 : 66
        case .tall: kind.usesOverlayTiming ? 44 : 96
        }
    }
}

extension TimelineWaveformSize {
    var scale: CGFloat { self == .small ? 0.55 : self == .large ? 1.35 : 1 }
}

struct TimelineView: UIViewRepresentable {
    let clips: [TimelineDisplayClip]
    let tracks: [TimelineTrack]
    let markers: [TimelineMarker]
    let transitions: [TimelineTransition]
    let transitionCuts: [TimelineTransitionEditing.Cut]
    let transitionDurationLimits: ClosedRange<Double>?
    let frameDuration: Double?
    /// Selected clip's keyframes used for playhead snapping. Visible diamonds
    /// come from each display clip, including clips outside the selection.
    let keyframeTimes: [Double]
    let assets: [ProjectMediaAsset]
    let assetFrames: [UUID: [UIImage]]
    let waveforms: [UUID: [Float]]
    let sourceRange: TimelineRange
    let minimumDuration: Double
    let name: String
    let currentTime: Double
    let selectedID: UUID?
    let selectedIDs: Set<UUID>
    let selectedTransitionID: UUID?
    let thumbnails: [UIImage]
    /// Points per second, owned by the view that hosts the timeline so the zoom
    /// control and the canvas's pinch stay in step.
    let pixelsPerSecond: Double
    /// Magnetic alignment for the playhead, trim handles and clip moves. The
    /// main video track still ripples when it is off: packing is how that track
    /// works, not a snap.
    let isSnappingEnabled: Bool
    /// Whether clips carry their file name and their length. Both are settings
    /// rather than state, so someone who would rather see the picture and the
    /// waveform can uncover them.
    let showsClipNames: Bool
    let showsClipDurations: Bool
    let onZoomChange: (Double) -> Void
    let onSelect: (UUID?) -> Void
    let onSelectMany: (Set<UUID>) -> Void
    let onSelectTransition: (UUID) -> Void
    let onAddTransition: (TimelineTransitionEditing.Cut) -> Void
    let onResizeTransition: (UUID, Double) -> Void
    let onSelectMarker: (TimelineMarker, UnitPoint) -> Void
    let onDragSelect: (UUID) -> Void
    let onOptions: (UUID) -> Void
    /// A media-bin drag let go over the timeline: the asset and the second it
    /// landed on.
    let onDropAsset: (UUID, Double) -> Void
    let onMoveClipToLayer: (UUID, TimelineLayerDropTarget, Double) -> Void
    let onToggleTrackVisibility: (UUID) -> Void
    let onToggleTrackLock: (UUID) -> Void
    let onToggleTrackMute: (UUID) -> Void
    let onSetTrackHeight: (UUID, TimelineTrackHeightChoice) -> Void
    let onSetWaveformSize: (UUID, TimelineWaveformSize) -> Void
    let onChooseTrackColor: (UUID) -> Void
    let onEdit: (UUID, TimelineGestureEdit, Double) -> Void
    let onTrimMany: (Set<UUID>, TimelineGestureEdit, Double) -> Void
    let onMoveMany: (Set<UUID>, Double) -> Void
    let onBeginEdit: () -> Void
    let onBeginSeek: () -> Void
    let onSeek: (Double) -> Void
    let onEndSeek: (Double) -> Void

    func makeUIView(context: Context) -> TimelineCanvas { TimelineCanvas() }
    func updateUIView(_ view: TimelineCanvas, context: Context) {
        view.clips = clips; view.sourceRange = sourceRange; view.name = name
        view.tracks = tracks; view.markers = markers; view.assets = assets; view.assetFrames = assetFrames
        view.transitions = transitions
        view.transitionCuts = transitionCuts
        view.transitionDurationLimits = transitionDurationLimits
        view.transitionFrameDuration = frameDuration
        view.keyframeTimes = keyframeTimes
        view.waveforms = waveforms
        view.minimumDuration = minimumDuration
        view.selectedID = selectedID; view.selectedIDs = selectedIDs; view.thumbnails = thumbnails
        view.selectedTransitionID = selectedTransitionID
        view.isSnappingEnabled = isSnappingEnabled
        view.showsClipNames = showsClipNames
        view.showsClipDurations = showsClipDurations
        view.onZoomChange = onZoomChange
        view.onDragSelect = onDragSelect
        view.onOptions = onOptions
        view.onDropAsset = onDropAsset
        view.onMoveClipToLayer = onMoveClipToLayer
        view.onToggleTrackVisibility = onToggleTrackVisibility
        view.onToggleTrackLock = onToggleTrackLock
        view.onToggleTrackMute = onToggleTrackMute
        view.onSetTrackHeight = onSetTrackHeight
        view.onSetWaveformSize = onSetWaveformSize
        view.onChooseTrackColor = onChooseTrackColor
        view.onEdit = onEdit; view.onTrimMany = onTrimMany; view.onMoveMany = onMoveMany
        view.onBeginEdit = onBeginEdit
        view.onSelect = onSelect; view.onBeginSeek = onBeginSeek
        view.onSelectMany = onSelectMany
        view.onSelectTransition = onSelectTransition
        view.onAddTransition = onAddTransition
        view.onResizeTransition = onResizeTransition
        view.onSelectMarker = onSelectMarker
        view.onSeek = onSeek; view.onEndSeek = onEndSeek
        view.applyExternalZoom(pixelsPerSecond)
        view.updateTrackControls()
        view.update(time: currentTime)
    }
    static func dismantleUIView(_ view: TimelineCanvas, coordinator: ()) { view.cancelInteraction() }
}

/// Only the viewport is drawn. UIScrollView supplies touch/inertia, not a giant
/// filmstrip view or thousands of ruler/thumbnail subviews.
///
/// The canvas owns interaction and the composition's geometry; everything it
/// puts on screen is drawn by `TimelineClipRenderer` and
/// `TimelineChromeRenderer`, and the track headers are real UIKit views. New
/// row types, overlays and badges are therefore added by describing them to a
/// renderer rather than by growing `draw(_:)`.
final class TimelineCanvas: UIView, UIScrollViewDelegate, UIGestureRecognizerDelegate {
    var clips: [TimelineDisplayClip] = []
    var tracks: [TimelineTrack] = []
    var markers: [TimelineMarker] = []
    var transitions: [TimelineTransition] = []
    var transitionCuts: [TimelineTransitionEditing.Cut] = []
    var transitionDurationLimits: ClosedRange<Double>?
    var transitionFrameDuration: Double?
    var keyframeTimes: [Double] = []
    var assets: [ProjectMediaAsset] = []
    var assetFrames: [UUID: [UIImage]] = [:]
    var waveforms: [UUID: [Float]] = [:] {
        // Envelopes for assets that have left the timeline are released here
        // rather than during drawing: membership changes with the document,
        // not sixty times a second while someone scrolls.
        didSet {
            guard waveforms.count != oldValue.count else { return }
            waveformCache.retain(assetIDs: Set(waveforms.keys))
        }
    }
    private func clipHeight(_ track: TimelineTrack?) -> CGFloat {
        let kind = track?.kind ?? .mainVideo
        let preferred = track.map { $0.resolvedHeight.points(for: $0.kind) }
            ?? TimelineTrackHeightChoice.regular.points(for: kind)
        // A row taller than the canvas is a row with its bottom cut off. When
        // the workspace hands the timeline less height than one row wants — a
        // short phone, or a picture someone dragged large — shrink the row
        // instead, down to the compact size. More rows than fit still scroll,
        // which is what scrolling is for; a single clipped row is just wrong.
        let available = bounds.height - TimelineMetrics.rowsTop - 4
        guard bounds.height > 0, available < preferred else { return preferred }
        return max(TimelineTrackHeightChoice.compact.points(for: kind), available)
    }
    private func clipHeight(trackID: UUID) -> CGFloat { clipHeight(tracks.first { $0.id == trackID }) }
    /// Cumulative top of a row within the scrolled content, so rows may differ in height.
    private func rowTop(_ index: Int, in rows: [TimelineTrack]? = nil) -> CGFloat {
        let rows = rows ?? displayTracks
        return rows.prefix(max(0, index)).reduce(0) { $0 + clipHeight($1) + TimelineMetrics.rowGap }
    }
    private var contentHeight: CGFloat { rowTop(displayTracks.count) + TimelineMetrics.rowsTop }
    private func rowOffset(_ clip: TimelineDisplayClip) -> CGFloat {
        if clip.id == ghost?.clip.id, let layerDropTarget {
            let destinationID: UUID
            switch layerDropTarget {
            case .track(let id): destinationID = id
            case .newTrack: destinationID = newOverlayPreviewID
            }
            if let row = displayTracks.firstIndex(where: { $0.id == destinationID }) {
                return rowTop(row) - scroll.contentOffset.y
            }
        }
        return rowTop(displayTracks.firstIndex(where: { $0.id == clip.placement.trackID }) ?? 0) - scroll.contentOffset.y
    }
    private func isLocked(_ clip: TimelineDisplayClip) -> Bool {
        clip.placement.isLocked || tracks.first(where: { $0.id == clip.placement.trackID })?.isLocked == true
    }
    var sourceRange: TimelineRange?
    var minimumDuration = 0.01
    var name = "Video"
    var selectedID: UUID?
    var selectedIDs: Set<UUID> = []
    var selectedTransitionID: UUID?
    var thumbnails: [UIImage] = []
    var isSnappingEnabled = true
    var showsClipNames = true
    var showsClipDurations = true
    var onZoomChange: ((Double) -> Void)?
    var onSelect: ((UUID?) -> Void)?
    var onSelectMany: ((Set<UUID>) -> Void)?
    var onSelectTransition: ((UUID) -> Void)?
    var onAddTransition: ((TimelineTransitionEditing.Cut) -> Void)?
    var onResizeTransition: ((UUID, Double) -> Void)?
    var onSelectMarker: ((TimelineMarker, UnitPoint) -> Void)?
    var onDragSelect: ((UUID) -> Void)?
    var onOptions: ((UUID) -> Void)?
    var onDropAsset: ((UUID, Double) -> Void)?
    /// Where a media-bin drag would land, while it is over the timeline.
    private var dropPreviewTime: Double?
    var onMoveClipToLayer: ((UUID, TimelineLayerDropTarget, Double) -> Void)?
    var onToggleTrackVisibility: ((UUID) -> Void)?
    var onToggleTrackLock: ((UUID) -> Void)?
    var onToggleTrackMute: ((UUID) -> Void)?
    var onSetTrackHeight: ((UUID, TimelineTrackHeightChoice) -> Void)?
    var onSetWaveformSize: ((UUID, TimelineWaveformSize) -> Void)?
    var onChooseTrackColor: ((UUID) -> Void)?
    private var layerDropTarget: TimelineLayerDropTarget?
    private let newOverlayPreviewID = UUID()
    private var displayTracks: [TimelineTrack] {
        guard case .newTrack(let kind, let index) = layerDropTarget else { return tracks }
        var result = tracks
        result.insert(.init(id: newOverlayPreviewID,
                            name: TimelineTrack.localizedName(TimelineTrack.defaultName(for: kind)), kind: kind),
                      at: min(max(0, index), result.count))
        return result
    }
    var onEdit: ((UUID, TimelineGestureEdit, Double) -> Void)?
    /// A shared trim delta relative to each participating clip's edge.
    var onTrimMany: ((Set<UUID>, TimelineGestureEdit, Double) -> Void)?
    var onMoveMany: ((Set<UUID>, Double) -> Void)?
    var onBeginEdit: (() -> Void)?
    private var editPan: UIPanGestureRecognizer!
    private var pendingTrimTarget: (clip: TimelineDisplayClip, operation: TimelineGestureEdit)?
    private var pendingTransitionResize: TimelineTransitionResize?
    private var transitionResize: TimelineTransitionResize?
    private var transitionDraftDuration: Double?
    private var ghost: (clip: TimelineDisplayClip, operation: TimelineGestureEdit, time: Double)?
    /// Captured at the start of a group gesture. Includes the grabbed clip.
    private var gestureClipIDs: Set<UUID> = []
    private var snappedBoundary: Double?
    private var hold: UILongPressGestureRecognizer!
    private var pinch: UIPinchGestureRecognizer!
    private var holdTouchDown: CGPoint?
    private var dragTimer: Timer?
    private var dragPoint = CGPoint.zero
    private var dragAnchor = 0.0
    private var holdOrigin = CGPoint.zero
    private var holdStarted = Date.distantPast
    private var heldOptionsClipID: UUID?
    private var hasMoved = false
    private var marqueeOrigin: CGPoint?
    private var marqueePoint: CGPoint?
    private var marqueeSelection: Set<UUID> = []
    /// Whether the edge scroll has taken the playhead with it, so the seek it
    /// opened is closed exactly once when the marquee ends.
    private var marqueeSeeking = false
    private var insertionPreview: [UUID: Double] {
        if layerDropTarget != nil { return [:] }
        guard let ghost, ghost.operation == .move else { return [:] }
        if !gestureClipIDs.isEmpty {
            let delta = ghost.time - ghost.clip.placement.timelineStart.seconds
            return Dictionary(uniqueKeysWithValues: clips.filter { gestureClipIDs.contains($0.id) }.map {
                ($0.id, $0.placement.timelineStart.seconds + delta)
            })
        }
        let others = clips.filter { $0.id != ghost.clip.id && $0.placement.trackID == ghost.clip.placement.trackID }
        if tracks.first(where: { $0.id == ghost.clip.placement.trackID })?.kind != .mainVideo { return [ghost.clip.id: ghost.time] }
        let index = others.firstIndex { ghost.time < $0.placement.timelineStart.seconds + $0.placement.duration.seconds/2 } ?? others.count
        let length = ghost.clip.placement.duration.seconds
        let oldEnd = ghost.clip.placement.timelineStart.seconds + length
        var starts = others.map { $0.placement.timelineStart.seconds - ($0.placement.timelineStart.seconds >= oldEnd ? length : 0) }
        let destination = index < starts.count ? starts[index] : (starts.last ?? 0) + (others.last?.placement.duration.seconds ?? 0)
        for i in index..<starts.count { starts[i] += length }
        guard !zip(others, starts).contains(where: { clip, start in
            clip.placement.isLocked && abs(clip.placement.timelineStart.seconds - start) > 1e-7
        }) else { return [:] }
        var result = Dictionary(uniqueKeysWithValues: zip(others.map(\.id), starts))
        result[ghost.clip.id] = destination
        return result
    }
    private var trimPreview: [UUID: (start: Double, end: Double, offset: Double)] {
        guard let ghost, ghost.operation != .move,
              tracks.first(where: { $0.id == ghost.clip.placement.trackID })?.ripplesTrimsAndDeletes == true else { return [:] }
        return Self.rippleTrimPreview(
            clips: clips, trackID: ghost.clip.placement.trackID,
            trimmedIDs: gestureClipIDs.union([ghost.clip.id]),
            anchorID: ghost.clip.id,
            operation: ghost.operation,
            delta: ghost.time - trimEdge(of: ghost.clip, operation: ghost.operation))
    }

    /// Keep the grabbed edge under the finger while previewing the packed
    /// order. A recovered head can occupy the empty area before zero during
    /// the drag; committing packs the row back to zero.
    static func rippleTrimPreview(
        clips: [TimelineDisplayClip], trackID: UUID, trimmedIDs: Set<UUID>,
        anchorID: UUID, operation: TimelineGestureEdit, delta: Double
    ) -> [UUID: (start: Double, end: Double, offset: Double)] {
        var result: [UUID: (start: Double, end: Double, offset: Double)] = [:]
        var cursor = 0.0
        for clip in clips.filter({ $0.placement.trackID == trackID })
            .sorted(by: { $0.placement.timelineStart < $1.placement.timelineStart }) {
            let travel = trimmedIDs.contains(clip.id) ? delta : 0
            let length = clip.placement.duration.seconds + (operation == .trimStart ? -travel : travel)
            result[clip.id] = (cursor, cursor + length, operation == .trimStart ? travel : 0)
            cursor += length
        }
        if operation == .trimStart,
           let anchor = clips.first(where: { $0.id == anchorID }),
           let packed = result[anchorID] {
            let shift = anchor.placement.timelineStart.seconds + delta - packed.start
            for id in Array(result.keys) {
                result[id]!.start += shift
                result[id]!.end += shift
            }
        }
        return result
    }
    var onBeginSeek: (() -> Void)?
    var onSeek: ((Double) -> Void)?
    var onEndSeek: ((Double) -> Void)?
    private let scroll = UIScrollView()
    /// Opaque backing for the header column, so clips scrolling past never show
    /// through the gaps between one header and the next.
    private let headerBackdrop = TimelinePassthroughView()
    private var trackHeaders: [UUID: TimelineTrackHeaderView] = [:]
    private let waveformCache = TimelineWaveformCache()
    private var zoom = 48.0
    private var currentTime = 0.0
    private var spokenPosition = (elapsed: -1, total: -1, selected: false)
    private var interacting = false
    private var updating = false
    private var pinching = false
    private var playheadSnap: Double?
    private var revealedSelection: UUID?
    private var duration: Double { clips.compactMap { try? $0.placement.range.end.seconds }.max() ?? 0 }
    /// Left edge of the scrolling content: everything left of it belongs to the
    /// track headers.
    private var contentLeft: CGFloat { TimelineMetrics.headerWidth(for: bounds.width) }
    private var viewport: TimelineViewport {
        .init(pixelsPerSecond: zoom, width: bounds.width,
              offset: interacting && !pinching ? currentTime * zoom : scroll.contentOffset.x)
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = TimelineTheme.background
        scroll.backgroundColor = .clear
        scroll.isOpaque = false
        scroll.delegate = self
        scroll.showsHorizontalScrollIndicator = false
        scroll.showsVerticalScrollIndicator = false
        scroll.alwaysBounceHorizontal = false
        scroll.bounces = false
        scroll.isDirectionalLockEnabled = true
        scroll.decelerationRate = .fast
        scroll.contentInsetAdjustmentBehavior = .never
        addSubview(scroll)
        headerBackdrop.backgroundColor = TimelineTheme.background
        headerBackdrop.isOpaque = true
        addSubview(headerBackdrop)
        editPan = UIPanGestureRecognizer(target: self, action: #selector(edited(_:)))
        editPan.maximumNumberOfTouches = 1
        editPan.delegate = self
        scroll.addGestureRecognizer(editPan)
        scroll.panGestureRecognizer.require(toFail: editPan)
        #if !targetEnvironment(macCatalyst)
        scroll.panGestureRecognizer.maximumNumberOfTouches = 1
        #endif
        hold = UILongPressGestureRecognizer(target: self, action: #selector(held(_:)))
        hold.minimumPressDuration = 0.25
        hold.allowableMovement = 10
        hold.delegate = self
        scroll.addGestureRecognizer(hold)
        scroll.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tapped(_:))))
        // Right-click, which a trackpad's two-finger tap and a Magic Mouse's
        // right side both produce. Holding a clip is how a touch screen asks
        // for the same menu; on a desktop that gesture is a drag, so the menu
        // needs a button of its own rather than a duration.
        let secondaryClick = UITapGestureRecognizer(target: self, action: #selector(secondaryClicked(_:)))
        secondaryClick.buttonMaskRequired = .secondary
        // `buttonMaskRequired` filters BUTTONS, and a finger presses none, so
        // on its own it does not exclude direct touches — every tap on the
        // timeline opened the clip menu on iPad and iPhone. Restricting the
        // recogniser to an indirect pointer is what actually makes this a
        // trackpad and mouse gesture. Touch keeps hold-to-open, unchanged.
        secondaryClick.allowedTouchTypes = [NSNumber(value: UITouch.TouchType.indirectPointer.rawValue)]
        scroll.addGestureRecognizer(secondaryClick)
        addInteraction(UIDropInteraction(delegate: self))
        pinch = UIPinchGestureRecognizer(target: self, action: #selector(gradeLabTimelinePinched(_:)))
        pinch.delegate = self
        addGestureRecognizer(pinch)
        isAccessibilityElement = true
        accessibilityLabel = String(localized: "Video and audio timeline")
        accessibilityTraits = .adjustable
        accessibilityHint = String(localized: "Swipe up or down to seek one second. Pinch to zoom. Hold a clip and drag sideways to move it or vertically to move it to another layer.")
        accessibilityCustomActions = [
            UIAccessibilityCustomAction(name: String(localized: "Edit marker at playhead"), target: self,
                                        selector: #selector(gradeLabEditMarkerAtPlayhead)),
            UIAccessibilityCustomAction(name: String(localized: "Transitions at playhead"), target: self,
                                        selector: #selector(gradeLabOpenTransitionAtPlayhead)),
            UIAccessibilityCustomAction(name: String(localized: "Select clip"), target: self, selector: #selector(selectClip)),
            UIAccessibilityCustomAction(name: String(localized: "Deselect clip"), target: self, selector: #selector(deselectClip)),
            UIAccessibilityCustomAction(name: String(localized: "Zoom in"), target: self, selector: #selector(zoomIn)),
            UIAccessibilityCustomAction(name: String(localized: "Zoom out"), target: self, selector: #selector(zoomOut))
        ]
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

    override func layoutSubviews() {
        super.layoutSubviews()
        updating = true
        scroll.frame = bounds
        headerBackdrop.frame = CGRect(x: 0, y: TimelineMetrics.rulerHeight, width: contentLeft,
                                      height: max(0, bounds.height - TimelineMetrics.rulerHeight))
        scroll.contentSize = CGSize(width: duration * zoom + bounds.width, height: max(bounds.height, contentHeight))
        if ghost == nil && !interacting { scroll.contentOffset.x = currentTime * zoom }
        updating = false
        layoutTrackControls()
        setNeedsDisplay()
    }

    func update(time: Double) {
        if !interacting && ghost == nil {
            currentTime = min(duration, max(0, time))
            updating = true
            scroll.contentSize = CGSize(width: duration * zoom + bounds.width, height: max(bounds.height, contentHeight))
            scroll.contentOffset.x = currentTime * zoom
            if selectedID != revealedSelection, let clip = clips.first(where: { $0.id == selectedID }),
               let row = tracks.firstIndex(where: { $0.id == clip.placement.trackID }) {
                let top = rowTop(row)
                let bottom = top + clipHeight(trackID: clip.placement.trackID) + 44
                if top < scroll.contentOffset.y { scroll.contentOffset.y = top }
                else if bottom > scroll.contentOffset.y+bounds.height {
                    scroll.contentOffset.y = max(0, min(scroll.contentSize.height-bounds.height, bottom-bounds.height))
                }
                revealedSelection = selectedID
            }
            updating = false
        }
        // The playhead updates every frame, but VoiceOver announces whole seconds.
        let position = (elapsed: Int(currentTime), total: Int(duration), selected: selectedID != nil)
        if spokenPosition != position {
            spokenPosition = position
            let selection = position.selected ? String(localized: "clip selected") : String(localized: "no selection")
            accessibilityValue = String(localized: "\(position.elapsed) of \(position.total) seconds, \(selection)")
        }
        setNeedsDisplay()
    }

    /// Adopts a zoom chosen outside the canvas — the slider, or its own pinch
    /// having been reported back through SwiftUI state. Ignored mid-pinch so a
    /// live gesture is never fought by a stale value.
    func applyExternalZoom(_ value: Double) {
        guard !pinching, transitionResize == nil, value.isFinite, abs(value - zoom) > 0.0001 else { return }
        setZoom(value, notifying: false)
    }

    func scrollViewWillBeginDragging(_ scrollView: UIScrollView) { beginInteraction() }
    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        layoutTrackControls()
        guard !updating, interacting, !pinching else { return }
        let rawTime = min(duration, max(0, scroll.contentOffset.x / zoom))
        // Keep raw touch travel independent from the displayed snapped position,
        // so the magnet releases naturally rather than trapping the scroll view.
        if let playheadSnap, abs(rawTime-playheadSnap) * zoom <= 22 {
            currentTime = playheadSnap
        } else {
            let snapped = TimelineEditing.snapPlayhead(rawTime, clips: clips, markers: markers, keyframes: keyframeTimes, tolerance: snapTolerance(12))
            let boundary = snapped != rawTime ? snapped : nil
            if boundary != nil && boundary != playheadSnap { UISelectionFeedbackGenerator().selectionChanged() }
            playheadSnap = boundary
            currentTime = snapped
        }
        onSeek?(currentTime)
        setNeedsDisplay()
    }
    func scrollViewDidEndDragging(_ scrollView: UIScrollView, willDecelerate decelerate: Bool) {
        if !decelerate && !pinching { endInteraction() }
    }
    func scrollViewDidEndDecelerating(_ scrollView: UIScrollView) { if !pinching { endInteraction() } }
    func scrollViewWillEndDragging(_ scrollView: UIScrollView, withVelocity velocity: CGPoint,
                                  targetContentOffset: UnsafeMutablePointer<CGPoint>) {
        let seconds = targetContentOffset.pointee.x / zoom
        if let playheadSnap, abs(scrollView.contentOffset.x/zoom-playheadSnap) * zoom <= 22 {
            targetContentOffset.pointee.x = playheadSnap * zoom
        } else {
            targetContentOffset.pointee.x = TimelineEditing.snapPlayhead(seconds, clips: clips, markers: markers, keyframes: keyframeTimes, tolerance: snapTolerance(12)) * zoom
        }
    }

    /// Magnet strength in seconds for a given touch slack in points, or zero
    /// when the magnet button is off.
    private func snapTolerance(_ points: Double) -> Double {
        isSnappingEnabled ? points / zoom : 0
    }

    private func beginInteraction() {
        guard !interacting else { return }
        playheadSnap = nil
        interacting = true; onBeginSeek?()
    }
    private func endInteraction(snap: Bool = true) {
        guard interacting else { return }
        if snap {
            let snapped = TimelineEditing.snapPlayhead(currentTime, clips: clips, markers: markers, keyframes: keyframeTimes, tolerance: snapTolerance(10))
            if snapped != currentTime { UISelectionFeedbackGenerator().selectionChanged() }
            currentTime = snapped
        }
        updating = true; scroll.contentOffset.x = currentTime * zoom; updating = false
        interacting = false; onEndSeek?(currentTime)
        playheadSnap = nil
    }
    func cancelInteraction() {
        // Leaving the editor must never resume playback through a delayed seek.
        interacting = false
        pinching = false
        dragTimer?.invalidate(); dragTimer = nil; ghost = nil; layerDropTarget = nil
        gestureClipIDs = []
        pendingTrimTarget = nil
        pendingTransitionResize = nil
        transitionResize = nil
        transitionDraftDuration = nil
        holdTouchDown = nil
        heldOptionsClipID = nil
        marqueeOrigin = nil; marqueePoint = nil; marqueeSelection = []
        scroll.panGestureRecognizer.isEnabled = true
        scroll.delegate = nil
    }

    @objc private func tapped(_ recognizer: UITapGestureRecognizer) {
        handleTap(at: recognizer.location(in: self))
    }

    /// Marker editing is a separate tap route: opening it must not seek,
    /// select/deselect a clip, or start a trim/move transaction.
    func handleTap(at point: CGPoint) {
        guard !interacting, !pinching, ghost == nil, transitionResize == nil else { return }
        // The header column is a control panel, not timeline content.
        guard point.x >= contentLeft else { return }
        if let marker = hitMarker(at: point) {
            let anchor = UnitPoint(x: viewport.x(for: marker.time.seconds) / max(1, bounds.width),
                                   y: TimelineMetrics.markerCenterY / max(1, bounds.height))
            onSelectMarker?(marker, anchor)
        } else if point.y < TimelineMetrics.rulerHeight {
            seek(to: viewport.seconds(at: point.x, duration: duration))
        } else if let control = hitTransition(at: point) {
            openTransition(control)
        } else {
            onSelect?(hitClip(at: point)?.id)
        }
    }

    func hitMarker(at point: CGPoint) -> TimelineMarker? {
        guard point.x >= contentLeft, point.x <= bounds.width,
              point.y >= 0, point.y < TimelineMetrics.rulerHeight else { return nil }
        // Nearest wins when zoomed-out markers share a touch target. The list
        // remains available for markers too tightly packed to tap individually.
        return markers.filter {
            let x = viewport.x(for: $0.time.seconds)
            return x >= contentLeft && x <= bounds.width && abs(x - point.x) <= TimelineMetrics.markerHitSlop
        }.min {
            abs(viewport.x(for: $0.time.seconds) - point.x) < abs(viewport.x(for: $1.time.seconds) - point.x)
        }
    }
    /// A secondary click on a clip opens its options. On empty timeline or on
    /// the ruler it does nothing, rather than opening a menu about no clip.
    @objc private func secondaryClicked(_ recognizer: UITapGestureRecognizer) {
        let point = recognizer.location(in: self)
        guard point.x >= contentLeft, point.y >= TimelineMetrics.rulerHeight,
              let clip = hitClip(at: point) else { return }
        onOptions?(clip.id)
    }

    private func setDropPreview(_ time: Double?) {
        guard dropPreviewTime != time else { return }
        dropPreviewTime = time
        setNeedsDisplay()
    }

    @objc private func gradeLabTimelinePinched(_ recognizer: UIPinchGestureRecognizer) {
        switch recognizer.state {
        case .began:
            pinching = true
            // The second finger takes over without committing a trim or a clip drag.
            editPan.isEnabled = false
            hold.isEnabled = false
            scroll.panGestureRecognizer.isEnabled = false
            scroll.setContentOffset(scroll.contentOffset, animated: false)
            endInteraction(snap: false)
            fallthrough
        case .changed:
            // Keep the canvas responsive and update the SwiftUI slider on release.
            setZoom(zoom * recognizer.scale, notifying: false)
            recognizer.scale = 1
        case .ended, .cancelled, .failed:
            guard pinching else { return }
            pinching = false
            editPan.isEnabled = true
            hold.isEnabled = true
            scroll.panGestureRecognizer.isEnabled = true
            onZoomChange?(zoom)
        default: break
        }
    }
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        gestureRecognizer === pinch || otherGestureRecognizer === pinch
    }
    private func setZoom(_ value: Double, notifying: Bool = true) {
        guard value.isFinite else { return }
        let clamped = min(TimelineViewport.zoomRange.upperBound, max(TimelineViewport.zoomRange.lowerBound, value))
        guard clamped != zoom else { return }
        zoom = clamped
        updating = true
        scroll.contentSize.width = duration * zoom + bounds.width
        scroll.contentOffset.x = currentTime * zoom
        updating = false
        if notifying { onZoomChange?(zoom) }
        setNeedsDisplay()
    }
    private func seek(to time: Double) {
        beginInteraction(); currentTime = min(duration, max(0, time))
        onSeek?(currentTime); endInteraction(); update(time: currentTime)
    }
    override func accessibilityIncrement() { seek(to: currentTime + 1) }
    override func accessibilityDecrement() { seek(to: currentTime - 1) }
    @objc private func gradeLabEditMarkerAtPlayhead() -> Bool {
        guard let marker = markers.first(where: { abs($0.time.seconds - currentTime) < minimumDuration / 2 }) else { return false }
        onSelectMarker?(marker, UnitPoint(x: 0.5, y: TimelineMetrics.markerCenterY / max(1, bounds.height)))
        return true
    }
    @objc private func gradeLabOpenTransitionAtPlayhead() -> Bool {
        let tolerance = max(0.04, (transitionFrameDuration ?? 1 / 30.0) * 2)
        let candidates = transitionControls(in: displayTracks).filter { control in
            let time = control.transition?.editTime.seconds ?? control.cut?.time.seconds ?? -1
            return abs(time - currentTime) <= tolerance
        }
        let selectedTrack = clips.first(where: { $0.id == selectedID })?.placement.trackID
            ?? tracks.first(where: { $0.kind == .mainVideo })?.id
        guard let control = candidates.first(where: { $0.trackID == selectedTrack }) ?? candidates.first else { return false }
        openTransition(control)
        return true
    }

    @objc private func selectClip() -> Bool {
        let atPlayhead = clips.first { $0.placement.timelineStart.seconds <= currentTime && currentTime < ((try? $0.placement.range.end.seconds) ?? 0) }
        onSelect?(atPlayhead?.id ?? clips.first?.id); return true
    }
    @objc private func deselectClip() -> Bool { onSelect?(nil); return true }
    @objc private func zoomIn() -> Bool { setZoom(zoom * 2); return true }
    @objc private func zoomOut() -> Bool { setZoom(zoom / 2); return true }

    // MARK: - Drawing

    override func draw(_ rect: CGRect) {
        guard let context = UIGraphicsGetCurrentContext() else { return }
        let geometry = viewport
        let rows = displayTracks
        let chrome = TimelineChromeRenderer(context: context, canvas: bounds,
                                            geometry: geometry, contentLeft: contentLeft)
        // Clips are culled and their chips pinned against the content area, so
        // nothing is drawn under the header column and a name chip stops at
        // the timeline's own left edge.
        let content = CGRect(x: contentLeft, y: 0, width: max(0, bounds.width - contentLeft),
                             height: bounds.height)
        let clipRenderer = TimelineClipRenderer(context: context, canvas: content, geometry: geometry,
                                                pixelsPerSecond: zoom, waveformCache: waveformCache)

        context.saveGState()
        context.clip(to: CGRect(x: 0, y: TimelineMetrics.rulerHeight, width: bounds.width,
                                height: max(0, bounds.height - TimelineMetrics.rulerHeight)))

        // Lanes first: a track reads as a channel that continues past its last
        // clip rather than as rectangles floating in space.
        let laneWidth = max(0, bounds.width - contentLeft)
        for (index, track) in rows.enumerated() {
            let top = TimelineMetrics.rowsTop + rowTop(index, in: rows) - scroll.contentOffset.y
            let height = clipHeight(track)
            guard top + height >= TimelineMetrics.rulerHeight, top <= bounds.height else { continue }
            let isPreview = track.id == newOverlayPreviewID
            chrome.drawLane(CGRect(x: contentLeft, y: top, width: laneWidth, height: height),
                            isDropTarget: isPreview)
            if isPreview {
                let attributes: [NSAttributedString.Key: Any] = [
                    .font: UIFont.systemFont(ofSize: 10, weight: .semibold),
                    .foregroundColor: TimelineTheme.accent
                ]
                (String(localized: "New overlay") as NSString).draw(
                    at: CGPoint(x: contentLeft + 10, y: top + height / 2 - 7), withAttributes: attributes)
            }
        }

        let insertion = insertionPreview
        let trimming = trimPreview
        for clip in clips {
            clipRenderer.draw(presentation(for: clip, insertion: insertion, trimming: trimming))
        }

        if ghost == nil {
            let controls = transitionControls(in: rows)
            for control in controls where control.transition?.id == nil || control.transition?.id != selectedTransitionID {
                chrome.drawTransitionControl(at: control.center, isAdd: control.transition == nil, isSelected: false)
            }
            if let active = controls.first(where: { $0.transition?.id != nil && $0.transition?.id == selectedTransitionID }),
               let transition = active.transition {
                let duration = transitionDraftDuration ?? transition.duration.seconds
                let layout = TimelineTransitionHandleLayout(center: active.center, duration: duration, zoom: zoom)
                let resizable = transitionDurationLimits.map { $0.lowerBound < $0.upperBound } ?? false
                chrome.drawTransitionSpan(layout, resizable: resizable)
                if transitionDraftDuration != nil {
                    chrome.drawTransitionDuration(duration, at: active.center, frameDuration: transitionFrameDuration)
                } else {
                    chrome.drawTransitionControl(at: active.center, isAdd: false, isSelected: true)
                }
            }
        }

        if let ghost, ghost.operation == .move, let start = insertion[ghost.clip.id] {
            let top = TimelineMetrics.rowsTop + rowOffset(ghost.clip) - 4
            chrome.drawInsertionLine(x: geometry.x(for: start), top: top,
                                     height: clipHeight(trackID: ghost.clip.placement.trackID) + 8)
        }
        if let dropPreviewTime {
            chrome.drawInsertionLine(x: geometry.x(for: dropPreviewTime), top: TimelineMetrics.rulerHeight,
                                     height: max(0, bounds.height - TimelineMetrics.rulerHeight))
        }
        if let selectionRect = marqueeRect { chrome.drawMarquee(selectionRect) }
        context.restoreGState()

        // Chrome above the rows: the ruler repaints its own band, so a clip
        // scrolled up can never bleed into it.
        chrome.drawRuler(scale: TimelineRulerScale(pixelsPerSecond: zoom, frameDuration: minimumDuration),
                         duration: duration)
        for marker in markers { chrome.drawMarker(at: geometry.x(for: marker.time.seconds), color: marker.color) }
        if let boundary = snappedBoundary ?? playheadSnap {
            chrome.drawSnapIndicator(at: geometry.x(for: boundary))
        }
        chrome.drawPlayhead(at: bounds.midX, time: currentTime, isScrubbing: interacting)
    }

    /// Resolves one clip's appearance, including any live trim or move ghost.
    /// The renderer sees only the result, never the timeline.
    private func presentation(for clip: TimelineDisplayClip, insertion: [UUID: Double],
                              trimming: [UUID: (start: Double, end: Double, offset: Double)]) -> TimelineClipPresentation {
        let asset = assets.first { $0.id == clip.assetID }
        let assetRange = asset?.sourceRange
        var start = clip.placement.timelineStart.seconds
        var end = (try? clip.placement.range.end.seconds) ?? start
        var trimOffset = 0.0
        if let preview = trimming[clip.id] {
            start = preview.start
            end = preview.end
            trimOffset = preview.offset
        } else if let ghost, ghost.operation != .move,
           ghost.clip.id == clip.id || gestureClipIDs.contains(clip.id) {
            // Partners move by the anchor's travel, so the preview shows the
            // same relationship the commit will produce.
            let delta = ghost.time - trimEdge(of: ghost.clip, operation: ghost.operation)
            switch ghost.operation {
            case .move: break
            case .trimStart:
                start = clip.placement.timelineStart.seconds + delta
                trimOffset = delta
            case .trimEnd:
                end = ((try? clip.placement.range.end.seconds) ?? end) + delta
            }
        }
        if let position = insertion[clip.id] { start = position; end = start + clip.placement.duration.seconds }

        let geometry = viewport
        let left = geometry.x(for: start), right = geometry.x(for: end)
        let track = tracks.first { $0.id == clip.placement.trackID }
        let title = clip.title
            ?? asset?.audioName
            ?? (asset?.stillImage != nil ? String(localized: "Image overlay") : nil)
            ?? asset?.videoMetadata?.fileName
            ?? name

        var presentation = TimelineClipPresentation(
            clip: clip,
            rect: CGRect(x: left, y: TimelineMetrics.rowsTop + rowOffset(clip),
                         width: max(1, right - left), height: clipHeight(trackID: clip.placement.trackID)),
            title: title,
            duration: max(0, end - start))
        presentation.isSelected = selectedIDs.contains(clip.id) || marqueeSelection.contains(clip.id)
        presentation.showsTrimHandles = selectedIDs.contains(clip.id) && marqueeOrigin == nil
        presentation.isLocked = isLocked(clip)
        presentation.isDimmed = track?.isEnabled == false
        presentation.labelColor = track?.labelColor
        presentation.isStillImage = asset?.stillImage != nil
        presentation.showsName = showsClipNames
        presentation.showsDuration = showsClipDurations
        presentation.mapping = TimelineSourceMapping(
            sourceStart: clip.sourceRange.start.seconds + trimOffset * clip.speed,
            speed: clip.speed,
            assetStart: assetRange?.start.seconds ?? 0,
            assetDuration: assetRange?.duration.seconds ?? max(0.001, clip.sourceRange.duration.seconds),
            map: clip.timeMap,
            trimOffset: trimOffset,
            clipSourceStart: clip.sourceRange.start.seconds)
        presentation.thumbnails = clip.isAudio ? [] : (assetFrames[clip.assetID] ?? [])
        if clip.isAudio || clip.embeddedAudio != nil {
            presentation.waveform = waveformCache.waveform(for: clip.assetID, peaks: waveforms[clip.assetID] ?? [])
            presentation.waveformScale = track?.resolvedWaveformSize.scale ?? 1
        }
        presentation.fade = clip.fade
        let keyframeShift = start - clip.placement.timelineStart.seconds - trimOffset
        presentation.keyframeTimes = clip.keyframeTimes.map { $0 + keyframeShift }
        return presentation
    }

    private struct TransitionControl {
        let center: CGPoint
        let trackID: UUID
        var cut: TimelineTransitionEditing.Cut?
        var transition: TimelineTransition?
    }

    private func transitionControls(in rows: [TimelineTrack]) -> [TransitionControl] {
        var rowCenters: [UUID: CGFloat] = [:]
        var top = TimelineMetrics.rowsTop - scroll.contentOffset.y
        for track in rows {
            let height = clipHeight(track)
            rowCenters[track.id] = top + height / 2
            top += height + TimelineMetrics.rowGap
        }
        let clipTracks = Dictionary(uniqueKeysWithValues: clips.map { ($0.id, $0.placement.trackID) })
        let installed = Set(transitions.filter(\.enabled).map(\.outgoingClipID))
        let existing = transitions.compactMap { transition -> TransitionControl? in
            guard transition.enabled, let trackID = clipTracks[transition.outgoingClipID],
                  let y = rowCenters[trackID] else { return nil }
            return TransitionControl(center: CGPoint(x: viewport.x(for: transition.editTime.seconds), y: y),
                                     trackID: trackID, transition: transition)
        }
        return existing + transitionCuts.compactMap { cut in
            guard !installed.contains(cut.outgoingID), let y = rowCenters[cut.trackID] else { return nil }
            return TransitionControl(center: CGPoint(x: viewport.x(for: cut.time.seconds), y: y),
                                     trackID: cut.trackID, cut: cut)
        }
    }

    private func openTransition(_ control: TransitionControl) {
        if let transition = control.transition { onSelectTransition?(transition.id) }
        else if let cut = control.cut { onAddTransition?(cut) }
    }

    // MARK: - Hit testing

    private func hitClip(at point: CGPoint) -> TimelineDisplayClip? {
        guard point.x >= contentLeft else { return nil }
        return clips.first {
            let top = TimelineMetrics.rowsTop + rowOffset($0)
            guard (top...(top + clipHeight(trackID: $0.placement.trackID))).contains(point.y) else { return false }
            let left = viewport.x(for: $0.placement.timelineStart.seconds)
            let right = viewport.x(for: (try? $0.placement.range.end.seconds) ?? 0)
            return point.x >= left && point.x <= right
        }
    }

    private func visibleRect(for clip: TimelineDisplayClip) -> CGRect {
        let left = viewport.x(for: clip.placement.timelineStart.seconds)
        let right = viewport.x(for: (try? clip.placement.range.end.seconds) ?? 0)
        return CGRect(x: left, y: TimelineMetrics.rowsTop + rowOffset(clip), width: max(1, right-left),
                      height: clipHeight(trackID: clip.placement.trackID))
    }

    private var marqueeRect: CGRect? {
        guard let origin = marqueeOrigin, let point = marqueePoint else { return nil }
        return CGRect(x: min(origin.x, point.x), y: min(origin.y, point.y),
                      width: abs(point.x-origin.x), height: abs(point.y-origin.y))
    }

    private func updateMarquee(to point: CGPoint) {
        marqueePoint = point
        guard let rect = marqueeRect else { return }
        let hit = Set(clips.filter { rect.intersects(visibleRect(for: $0)) }.map(\.id))
        if hit != marqueeSelection {
            UISelectionFeedbackGenerator().selectionChanged()
            marqueeSelection = hit
        }
        setNeedsDisplay()
    }

    private func finishMarquee(commit: Bool) {
        dragTimer?.invalidate(); dragTimer = nil
        heldOptionsClipID = nil
        // Finish the seek the edge scroll started, the same way letting go of a
        // scroll by hand does: settle the playhead and report it once.
        if marqueeSeeking { marqueeSeeking = false; endInteraction(snap: !pinching) }
        let selection = marqueeSelection
        marqueeOrigin = nil; marqueePoint = nil; marqueeSelection = []
        scroll.panGestureRecognizer.isEnabled = true
        if commit { onSelectMany?(selection) }
        setNeedsDisplay()
    }

    private func hitTransition(at point: CGPoint) -> TransitionControl? {
        guard point.x >= contentLeft, point.y >= TimelineMetrics.rulerHeight else { return nil }
        let hits = transitionControls(in: displayTracks).filter {
            $0.center.x >= contentLeft && $0.center.x <= bounds.maxX
                && $0.center.y >= TimelineMetrics.rulerHeight && $0.center.y <= bounds.maxY
                && abs(point.x - $0.center.x) <= 22 && abs(point.y - $0.center.y) <= 22
        }
        return hits.min {
            hypot($0.center.x - point.x, $0.center.y - point.y)
                < hypot($1.center.x - point.x, $1.center.y - point.y)
        }
    }

    func transitionResizeTarget(at point: CGPoint) -> TimelineTransitionResize? {
        guard point.x >= contentLeft, point.y >= TimelineMetrics.rulerHeight,
              let id = selectedTransitionID, let limits = transitionDurationLimits,
              limits.lowerBound < limits.upperBound,
              let control = transitionControls(in: displayTracks).first(where: { $0.transition?.id == id }),
              let transition = control.transition, control.center.y >= TimelineMetrics.rulerHeight,
              control.center.y <= bounds.maxY else { return nil }
        let layout = TimelineTransitionHandleLayout(center: control.center,
                                                     duration: transition.duration.seconds, zoom: zoom)
        guard let edge = layout.edge(at: point) else { return nil }
        return TimelineTransitionResize(id: id, edge: edge, duration: transition.duration.seconds,
                                        zoom: zoom, limits: limits, frameDuration: transitionFrameDuration)
    }

    /// The clip edge this operation moves.
    private func trimEdge(of clip: TimelineDisplayClip, operation: TimelineGestureEdit) -> Double {
        operation == .trimEnd
            ? ((try? clip.placement.range.end.seconds) ?? 0)
            : clip.placement.timelineStart.seconds
    }

    /// How far one clip's edge may travel: the neighbours on its row, the
    /// source it still has left, and one frame of minimum length.
    ///
    /// Pulled out of the drag so it can be asked about a clip that is NOT the
    /// one under the finger — a multi-clip trim has to know what every selected
    /// clip can give before it moves any of them.
    private func trimBounds(for clip: TimelineDisplayClip,
                            operation: TimelineGestureEdit) -> (lower: Double, upper: Double) {
        Self.trimBounds(for: clip, operation: operation, clips: clips, tracks: tracks,
                        assets: assets, minimumDuration: minimumDuration)
    }

    static func trimBounds(for clip: TimelineDisplayClip, operation: TimelineGestureEdit,
                           clips: [TimelineDisplayClip], tracks: [TimelineTrack],
                           assets: [ProjectMediaAsset],
                           minimumDuration: Double) -> (lower: Double, upper: Double) {
        let assetRange = assets.first { $0.id == clip.assetID }?.sourceRange
        let start = clip.placement.timelineStart.seconds
        let end = (try? clip.placement.range.end.seconds) ?? 0
        // The main video track ripples: it is repacked from zero after the
        // edit, so a neighbour moves along instead of stopping the handle. The
        // limits that remain are the ones that are real -- how much source
        // there is, and the minimum length.
        let ripples = tracks.first { $0.id == clip.placement.trackID }?.ripplesTrimsAndDeletes == true
        switch operation {
        case .move:
            return (-.greatestFiniteMagnitude, .greatestFiniteMagnitude)
        case .trimStart:
            let neighbours = clips.filter {
                $0.id != clip.id && $0.placement.trackID == clip.placement.trackID
                    && $0.placement.timelineStart.seconds < start
            }
            let isVideo = !clip.isAudio && !clip.usesOverlayTiming
            let previousLimit: Double
            if ripples {
                previousLimit = -Double.greatestFiniteMagnitude
            } else if let previousEnd = neighbours.compactMap({ try? $0.placement.range.end.seconds }).max() {
                previousLimit = previousEnd
            } else if isVideo {
                // A video moved to zero can still reveal its earlier source.
                // Its stored head stays at zero and its tail grows into the
                // free space before the next clip on this layer.
                let nextStart = clips.filter {
                    $0.id != clip.id && $0.placement.trackID == clip.placement.trackID
                        && $0.placement.timelineStart.seconds >= end
                }.map { $0.placement.timelineStart.seconds }.min()
                previousLimit = nextStart.map { end - $0 } ?? -Double.greatestFiniteMagnitude
            } else {
                previousLimit = 0
            }
            let available = clip.isReversed
                ? ((try? assetRange?.end.seconds) ?? end) - ((try? clip.sourceRange.end.seconds) ?? end)
                : clip.sourceRange.start.seconds - (assetRange?.start.seconds ?? 0)
            let headSpeed = ClipSpeed.clamped(clip.timeMap?.speed(atTimelineOffset: .zero) ?? clip.speed)
            let sourceLimit = clip.usesOverlayTiming ? 0 : start - available / headSpeed
            return (max(previousLimit, sourceLimit), end - minimumDuration)
        case .trimEnd:
            let nextStart = ripples ? Double.greatestFiniteMagnitude
                : clips.filter {
                    $0.id != clip.id && $0.placement.trackID == clip.placement.trackID
                        && $0.placement.timelineStart.seconds >= end
                }.map { $0.placement.timelineStart.seconds }.min() ?? .greatestFiniteMagnitude
            let isStill = assets.first { $0.id == clip.assetID }?.stillImage != nil
            let sourceEnd = isStill || clip.usesOverlayTiming
                ? Double.greatestFiniteMagnitude : ((try? assetRange?.end.seconds) ?? end)
            let clipSourceEnd = (try? clip.sourceRange.end.seconds) ?? end
            return (start + minimumDuration, min(nextStart, end + sourceEnd - clipSourceEnd))
        }
    }

    /// How far a trim may actually travel when it is carrying several clips.
    ///
    /// The narrowest of them decides. Letting each clip stop at its own limit
    /// instead would let the group drift apart mid-drag, which is not what
    /// grabbing one handle for all of them means — they came in with a fixed
    /// relationship and they should leave with it.
    static func clampedTrimDelta(
        _ proposed: Double,
        carried: [(edge: Double, limits: (lower: Double, upper: Double))]
    ) -> Double {
        carried.reduce(proposed) { delta, clip in
            max(clip.limits.lower - clip.edge, min(delta, clip.limits.upper - clip.edge))
        }
    }

    /// A gesture on a selected title or shape carries its peers even when the
    /// marquee also caught another kind of clip, such as the video underneath.
    private func selectedOverlayGroup(anchoredAt clip: TimelineDisplayClip) -> Set<UUID> {
        guard clip.usesOverlayTiming, selectedIDs.contains(clip.id) else { return [] }
        let peers = clips.filter { selectedIDs.contains($0.id) && $0.usesOverlayTiming && $0.kind == clip.kind }
        guard peers.count > 1 else { return [] }
        return Set(peers.filter { !isLocked($0) }.map(\.id))
    }

    private func operation(at point: CGPoint, clip: TimelineDisplayClip) -> TimelineGestureEdit? {
        let rect = visibleRect(for: clip)
        guard point.x >= contentLeft,
              point.y >= TimelineMetrics.rulerHeight,
              ((rect.minY - 6)...(rect.maxY + 6)).contains(point.y),
              !isLocked(clip) else { return nil }
        // Keep the full reach outside the clip, and leave a draggable body
        // between the handles when a short clip is zoomed out.
        let slop = TimelineMetrics.trimHitSlop
        let inner = min(slop, max(TimelineMetrics.trimHandleWidth(for: rect.width), rect.width / 4))
        if point.x <= rect.midX {
            return (rect.minX - slop...rect.minX + inner).contains(point.x) ? .trimStart : nil
        }
        return (rect.maxX - inner...rect.maxX + slop).contains(point.x) ? .trimEnd : nil
    }
    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard !pinching else { return false }
        if gestureRecognizer === hold {
            // Holding a clip moves it; holding open timeline space starts a
            // desktop-style marquee across as many rows as the drag crosses.
            let location = holdTouchDown ?? gestureRecognizer.location(in: self)
            return gestureRecognizer.numberOfTouches <= 1
                && location.y >= TimelineMetrics.rulerHeight && location.x >= contentLeft
                && trimTarget(at: location) == nil && hitTransition(at: location) == nil
                && transitionResizeTarget(at: location) == nil
        }
        guard gestureRecognizer === editPan else { return true }
        return pendingTrimTarget != nil || pendingTransitionResize != nil
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        if gestureRecognizer === pinch { return touch.location(in: self).x >= contentLeft }
        if gestureRecognizer === editPan {
            // Capture the actual touch-down before UIKit applies its pan
            // recognition threshold. The finger may be outside the handle's
            // hit region by the time the pan begins.
            let point = touch.location(in: self)
            pendingTransitionResize = transitionResizeTarget(at: point)
            pendingTrimTarget = pendingTransitionResize == nil ? trimTarget(at: point) : nil
            return pendingTrimTarget != nil || pendingTransitionResize != nil
        }
        // Holding a handle still means trim. Reserve it at touch-down so a
        // deliberate, slow grab cannot turn into moving the whole clip.
        guard gestureRecognizer === hold else { return true }
        let origin = touch.location(in: self)
        holdTouchDown = trimTarget(at: origin) == nil && hitTransition(at: origin) == nil
            && transitionResizeTarget(at: origin) == nil ? origin : nil
        return holdTouchDown != nil
    }

    /// The handle a touch has landed on, across the whole selection.
    ///
    /// The clip whose edge was grabbed becomes the anchor the drag follows, so
    /// it does not matter which of several selected clips the finger found.
    private func trimTarget(at point: CGPoint) -> (clip: TimelineDisplayClip, operation: TimelineGestureEdit)? {
        // A touch on a clip belongs to its own row before neighbouring slop.
        if let clip = hitClip(at: point) {
            guard selectedIDs.contains(clip.id), let operation = operation(at: point, clip: clip) else { return nil }
            return (clip, operation)
        }
        let ordered = clips.filter { selectedIDs.contains($0.id) }
            .sorted { ($0.id == selectedID ? 0 : 1) < ($1.id == selectedID ? 0 : 1) }
        for clip in ordered {
            if let operation = operation(at: point, clip: clip) { return (clip, operation) }
        }
        return nil
    }
    @objc private func edited(_ recognizer: UIPanGestureRecognizer) {
        if let resize = transitionResize ?? pendingTransitionResize {
            editTransitionDuration(resize, recognizer: recognizer)
            return
        }
        switch recognizer.state {
        case .began:
            guard let target = pendingTrimTarget else { return }
            onBeginEdit?()
            gestureClipIDs = selectedOverlayGroup(anchoredAt: target.clip)
            if gestureClipIDs.isEmpty, selectedIDs.count > 1 {
                gestureClipIDs = Set(clips.filter { selectedIDs.contains($0.id) && !isLocked($0) }.map(\.id))
            }
            ghost = (target.clip, target.operation,
                     trimEdge(of: target.clip, operation: target.operation))
            snappedBoundary = nil
            updateTrim(recognizer)
        case .changed:
            updateTrim(recognizer)
        case .ended, .cancelled, .failed:
            if recognizer.state == .ended {
                updateTrim(recognizer)
            }
            if recognizer.state == .ended, let ghost, ghost.operation != .move {
                if gestureClipIDs.isEmpty {
                    onEdit?(ghost.clip.id, ghost.operation, ghost.time)
                } else {
                    let delta = ghost.time - trimEdge(of: ghost.clip, operation: ghost.operation)
                    onTrimMany?(gestureClipIDs, ghost.operation, delta)
                }
            }
            gestureClipIDs = []
            ghost = nil; pendingTrimTarget = nil; snappedBoundary = nil; setNeedsDisplay()
        default: break
        }
    }

    private func editTransitionDuration(_ resize: TimelineTransitionResize, recognizer: UIPanGestureRecognizer) {
        switch recognizer.state {
        case .began:
            transitionResize = resize
            onBeginEdit?()
            fallthrough
        case .changed:
            transitionDraftDuration = resize.duration(at: recognizer.translation(in: self).x)
        case .ended, .cancelled, .failed:
            let final = resize.duration(at: recognizer.translation(in: self).x)
            transitionResize = nil
            pendingTransitionResize = nil
            transitionDraftDuration = nil
            if recognizer.state == .ended, final != resize.duration {
                onResizeTransition?(resize.id, final)
            }
        default: return
        }
        setNeedsDisplay()
    }

    private func updateTrim(_ recognizer: UIPanGestureRecognizer) {
        guard var ghost, ghost.operation != .move else { return }
        let base = trimEdge(of: ghost.clip, operation: ghost.operation)
        let restoringVideoHead = ghost.operation == .trimStart
            && !ghost.clip.isAudio && !ghost.clip.usesOverlayTiming
        let travel = base + recognizer.translation(in: self).x / zoom
        let rawTarget = restoringVideoHead ? travel : max(0, travel)
        // A title belongs to the edit, not just its otherwise-empty text
        // row. Its handles therefore see every picture cut and marker.
        let trackFilter = ghost.clip.usesOverlayTiming ? nil : ghost.clip.placement.trackID
        let snapClips = gestureClipIDs.isEmpty ? clips : clips.filter { !gestureClipIDs.contains($0.id) }
        let proposed = rawTarget < 0 ? rawTarget : TimelineEditing.snapClipEdge(
            rawTarget, clips: snapClips, markers: markers, excluding: ghost.clip.id,
            trackID: trackFilter, playhead: currentTime, tolerance: snapTolerance(14))
        let targetIsSticky = rawTarget >= 0 && snappedBoundary.map { abs($0-rawTarget) <= 22/zoom } == true
        var target = targetIsSticky ? snappedBoundary! : proposed
        let newSnap = target == rawTarget ? nil : target
        if let newSnap, newSnap != snappedBoundary { UISelectionFeedbackGenerator().selectionChanged() }
        snappedBoundary = newSnap
        let anchorLimits = trimBounds(for: ghost.clip, operation: ghost.operation)
        target = max(anchorLimits.lower, min(target, anchorLimits.upper))

        // Several clips selected: the handle drags them all by the same
        // amount, so they keep whatever lengths they already had relative
        // to each other. The travel is clamped to what the most restricted
        // of them can give — letting each stop at its own limit would let
        // the group drift apart mid-drag, which is not what grabbing one
        // handle for all of them means.
        if gestureClipIDs.isEmpty {
            ghost.time = target
        } else {
            let carried = clips.filter { gestureClipIDs.contains($0.id) }.map { clip in
                (edge: trimEdge(of: clip, operation: ghost.operation),
                 limits: trimBounds(for: clip, operation: ghost.operation))
            }
            ghost.time = base + Self.clampedTrimDelta(target - base, carried: carried)
            if ghost.time != target { snappedBoundary = nil }
        }
        self.ghost = ghost; setNeedsDisplay()
    }

    @objc private func held(_ recognizer: UILongPressGestureRecognizer) {
        switch recognizer.state {
        case .began:
            dragPoint = recognizer.location(in: self)
            let location = holdTouchDown ?? dragPoint
            holdTouchDown = nil
            let clip = hitClip(at: location)
            heldOptionsClipID = clip?.id
            holdOrigin = dragPoint
            holdStarted = .now
            hasMoved = false
            guard let clip, !isLocked(clip) else {
                marqueeOrigin = location
                marqueePoint = location
                marqueeSelection = []
                scroll.panGestureRecognizer.isEnabled = false
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                startDragTimer()
                setNeedsDisplay()
                return
            }
            onBeginEdit?()
            gestureClipIDs = selectedOverlayGroup(anchoredAt: clip)
            if !gestureClipIDs.isEmpty { heldOptionsClipID = nil }
            ghost = (clip, .move, clip.placement.timelineStart.seconds)
            snappedBoundary = nil; layerDropTarget = nil
            dragAnchor = (dragPoint.x + scroll.contentOffset.x - bounds.midX) / zoom - clip.placement.timelineStart.seconds
            scroll.panGestureRecognizer.isEnabled = false
            if gestureClipIDs.isEmpty {
                selectedID = clip.id
                onDragSelect?(clip.id)
            }
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            startDragTimer()
            setNeedsDisplay()
        case .changed:
            dragPoint = recognizer.location(in: self)
            let dx = abs(dragPoint.x - holdOrigin.x)
            let dy = abs(dragPoint.y - holdOrigin.y)
            if marqueeOrigin != nil {
                // A stationary hold opens the locked clip's options. Dragging
                // from it still starts a marquee, just as on empty space.
                if heldOptionsClipID != nil {
                    guard hypot(dx, dy) > 8 else { return }
                    heldOptionsClipID = nil
                }
                updateMarquee(to: dragPoint)
                return
            }
            guard ghost != nil else { return }
            let isGroup = !gestureClipIDs.isEmpty
            if (isGroup ? dx : hypot(dx, dy)) > 8 {
                hasMoved = true
                heldOptionsClipID = nil
            }
            if !isGroup, ghost != nil, layerDropTarget != nil || (dy > 24 && dy > dx * 1.2) {
                updateLayerDrag(); return
            }
            if hasMoved { updateDrag() }
        case .ended:
            if marqueeOrigin != nil { finishMarquee(commit: heldOptionsClipID == nil); return }
            let finished = hasMoved ? ghost : nil
            let destination = layerDropTarget
            let movedIDs = gestureClipIDs
            finishDrag()
            if let finished, let destination {
                onMoveClipToLayer?(finished.clip.id, destination, finished.time)
            } else if let finished, !movedIDs.isEmpty {
                onMoveMany?(movedIDs, finished.time - finished.clip.placement.timelineStart.seconds)
            } else if let finished {
                onEdit?(finished.clip.id, .move, finished.time)
            }
        case .cancelled, .failed:
            if marqueeOrigin != nil { finishMarquee(commit: false) }
            else { finishDrag() }
        default: break
        }
    }

    private func finishDrag() {
        dragTimer?.invalidate(); dragTimer = nil
        heldOptionsClipID = nil
        gestureClipIDs = []
        ghost = nil; snappedBoundary = nil; layerDropTarget = nil
        scroll.panGestureRecognizer.isEnabled = true
        updating = true
        scroll.contentSize.height = max(bounds.height, contentHeight)
        updating = false
        setNeedsDisplay()
    }

    private func startDragTimer() {
        dragTimer?.invalidate()
        dragTimer = Timer.scheduledTimer(withTimeInterval: 1.0 / 60, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.scrollWhileDragging() }
        }
        if let dragTimer { RunLoop.main.add(dragTimer, forMode: .common) }
    }

    /// How fast the timeline travels when a drag is held near an edge, and in
    /// which direction. Ramped by how far into the margin the finger is, so a
    /// gentle push creeps and a firm one covers ground.
    static func edgeScrollDelta(_ point: CGPoint, in region: CGRect,
                                margin: CGFloat, speed: CGFloat) -> CGVector {
        func axis(_ value: CGFloat, _ low: CGFloat, _ high: CGFloat) -> CGFloat {
            guard margin > 0, high > low else { return 0 }
            if value < low + margin { return -min(1, (low + margin - value) / margin) * speed }
            if value > high - margin { return min(1, (value - high + margin) / margin) * speed }
            return 0
        }
        return CGVector(dx: axis(point.x, region.minX, region.maxX),
                        dy: axis(point.y, region.minY, region.maxY))
    }

    private func edgeScrollDelta(_ point: CGPoint, margin: CGFloat, speed: CGFloat) -> CGVector {
        Self.edgeScrollDelta(point,
                             in: CGRect(x: contentLeft, y: TimelineMetrics.rulerHeight,
                                        width: max(0, bounds.width - contentLeft),
                                        height: max(0, bounds.height - TimelineMetrics.rulerHeight)),
                             margin: margin, speed: speed)
    }

    /// A marquee that cannot reach past the edge of the screen can only ever
    /// select what is already on it. Pushing the drag into either margin now
    /// travels the timeline underneath it, so the selection can run off the
    /// visible region in any direction.
    ///
    /// Sideways travel is a **seek**, not a scroll. This timeline pins the
    /// playhead to the middle of the screen and moves the film under it, so
    /// `contentOffset.x` is not an independent position — `layoutSubviews` and
    /// `update(time:)` both put it back to `currentTime * zoom` whenever
    /// nothing is being dragged. Writing the offset on its own is undone on the
    /// very next update, which is exactly what stopped this working. Taking the
    /// playhead along is also the only way to look further down the timeline
    /// here, and it is what dragging the timeline by hand already does.
    private func scrollWhileMarqueeing() {
        let delta = edgeScrollDelta(dragPoint, margin: 56, speed: 9)
        guard delta.dx != 0 || delta.dy != 0 else { return }
        let beforeX = scroll.contentOffset.x, beforeY = scroll.contentOffset.y
        if delta.dx != 0 {
            // `interacting` is what tells the update path to leave the offset
            // alone, and it is the same flag a scroll by hand raises.
            beginInteraction()
            marqueeSeeking = true
            currentTime = min(duration, max(0, currentTime + delta.dx / zoom))
            updating = true
            scroll.contentOffset.x = currentTime * zoom
            updating = false
            onSeek?(currentTime)
        }
        if delta.dy != 0 {
            updating = true
            scroll.contentOffset.y = max(0, min(max(0, scroll.contentSize.height-bounds.height), beforeY + delta.dy))
            updating = false
        }
        // The origin is a point on the timeline, not on the screen. The content
        // moved under it, so it has to move with the content or the rectangle
        // would slowly shear away from the clip it was anchored to.
        marqueeOrigin?.x -= scroll.contentOffset.x - beforeX
        marqueeOrigin?.y -= scroll.contentOffset.y - beforeY
        updateMarquee(to: dragPoint)
    }

    private func scrollWhileDragging() {
        if let id = heldOptionsClipID {
            guard Date.now.timeIntervalSince(holdStarted) >= 0.65 else { return }
            if marqueeOrigin != nil { finishMarquee(commit: false) }
            else { finishDrag() }
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            onOptions?(id)
            return
        }
        if marqueeOrigin != nil { scrollWhileMarqueeing(); return }
        guard ghost?.operation == .move else { return }
        if layerDropTarget != nil {
            let delta: CGFloat = dragPoint.y > bounds.height-24 ? 3 : dragPoint.y < 50 ? -3 : 0
            updating = true
            scroll.contentOffset.y = max(0, min(scroll.contentSize.height-bounds.height, scroll.contentOffset.y+delta))
            updating = false; updateLayerDrag(); return
        }
        guard hasMoved else { return }
        let edge = 44.0
        let speed = dragPoint.x < edge ? -min(1, (edge-dragPoint.x)/edge)
            : dragPoint.x > bounds.width-edge ? min(1, (dragPoint.x-bounds.width+edge)/edge) : 0
        guard speed != 0 else { return }
        updating = true
        scroll.contentOffset.x = min(duration*zoom, max(0, scroll.contentOffset.x + speed*4))
        updating = false
        updateDrag()
    }

    private func updateDrag() {
        guard var ghost else { return }
        let target = max(0, (dragPoint.x + scroll.contentOffset.x - bounds.midX) / zoom - dragAnchor)
        if tracks.first(where: { $0.id == ghost.clip.placement.trackID })?.kind != .mainVideo {
            let sticky = snappedBoundary.flatMap { abs($0-target) <= 22/zoom ? $0 : nil }
            let snapClips = gestureClipIDs.isEmpty ? clips : clips.filter { !gestureClipIDs.contains($0.id) }
            let destination = sticky ?? TimelineEditing.snapMovingClipStart(
                target, duration: ghost.clip.placement.duration.seconds,
                clips: snapClips, markers: markers, excluding: ghost.clip.id,
                playhead: currentTime, tolerance: snapTolerance(14))
            var position = destination
            if !gestureClipIDs.isEmpty {
                let start = ghost.clip.placement.timelineStart.seconds
                guard let limits = try? OverlayEditing.moveBounds(for: gestureClipIDs, in: tracks) else { return }
                let delta = max(limits.lower.seconds, min(destination - start, limits.upper?.seconds ?? .infinity))
                position = start + delta
            }
            let snap = position == destination && destination != target ? destination : nil
            if let snap, snap != snappedBoundary { UISelectionFeedbackGenerator().selectionChanged() }
            ghost.time = position; self.ghost = ghost
            snappedBoundary = snap
            setNeedsDisplay(); return
        }
        // Horizontal moves within the main row explicitly reorder whole clips.
        // Layer moves use updateLayerDrag instead, preserving absolute timing.
        let others = clips.filter { $0.id != ghost.clip.id && $0.placement.trackID == ghost.clip.placement.trackID }
        let next = others.first { target < $0.placement.timelineStart.seconds + $0.placement.duration.seconds/2 }
        let slot = next?.placement.timelineStart.seconds ?? ((try? others.last?.placement.range.end.seconds) ?? 0)
        if snappedBoundary != slot { UISelectionFeedbackGenerator().selectionChanged() }
        snappedBoundary = slot
        ghost.time = slot
        self.ghost = ghost
        setNeedsDisplay()
    }
    /// The rows a dragged clip may land on, and where a new one for it may be
    /// opened.
    ///
    /// A row holds one kind and, within that kind, a sequence. So the test is
    /// two-part: the row must take this kind of clip at all, and it must be free
    /// at the moment the clip would land — which is why the horizontal magnet
    /// has to have spoken before any of this is asked.
    static func canDrop(_ clip: TimelineDisplayClip, kind: TimelineTrack.Kind,
                        on track: TimelineTrack, startingAt start: Double) -> Bool {
        guard !track.isLocked else { return false }
        guard kind == .videoOverlay
            ? (track.kind == .mainVideo || track.kind == .videoOverlay)
            : track.kind == kind else { return false }
        // Layer transfers keep their drop time on the main row too. A busy row
        // offers a new layer instead of shifting the clips already on it.
        let end = start + clip.placement.duration.seconds
        return !track.items.contains { item in
            guard item.id != clip.id else { return false }
            let otherStart = item.placement.timelineStart.seconds
            let otherEnd = (try? item.placement.range.end.seconds) ?? otherStart
            return start < otherEnd && otherStart < end
        }
    }

    /// Where a new row of this kind belongs. Sound goes under the picture and
    /// drawn layers over it — a visual overlay below the main row would simply
    /// be hidden by it, and sound above the picture reads as a mistake.
    static func clampedInsertion(_ proposed: Int, kind: TimelineTrack.Kind,
                                 in tracks: [TimelineTrack]) -> Int {
        let main = tracks.firstIndex { $0.kind == .mainVideo } ?? tracks.count
        let bounded: Int
        switch kind {
        case .audio: bounded = max(proposed, main + 1)
        case .mainVideo: bounded = proposed
        case .videoOverlay, .text, .shape, .camera: bounded = min(proposed, main)
        }
        return min(max(bounded, 0), tracks.count)
    }

    private func updateLayerDrag() {
        guard let moving = ghost?.clip, !tracks.isEmpty else { return }
        let kind = Self.movingTrackKind(moving)

        // Horizontal travel stays live during a vertical layer drag, and it is
        // resolved FIRST: whether a row can take this clip depends on where
        // along it the clip would land, so the magnet — playhead, markers and
        // every other clip edge — has to have settled before a row is chosen.
        let raw = max(0, (dragPoint.x + scroll.contentOffset.x - bounds.midX) / zoom - dragAnchor)
        let sticky = snappedBoundary.flatMap { abs($0-raw) <= 22/zoom ? $0 : nil }
        let snapped = sticky ?? TimelineEditing.snapMovingClipStart(
            raw, duration: moving.placement.duration.seconds,
            clips: clips, markers: markers, excluding: moving.id,
            playhead: currentTime, tolerance: snapTolerance(14))
        if snapped != raw && snapped != snappedBoundary { UISelectionFeedbackGenerator().selectionChanged() }
        snappedBoundary = snapped == raw ? nil : snapped

        let y = dragPoint.y + scroll.contentOffset.y - TimelineMetrics.rowsTop
        let open = tracks.indices.filter {
            Self.canDrop(moving, kind: kind, on: tracks[$0], startingAt: snapped)
        }

        // The middle of a row is an existing-layer target. Its top/bottom edge
        // is a roomy insertion target, so users do not have to hit the tiny
        // eight-point gap exactly to create a layer.
        let existing = open.first { index in
            let top = rowTop(index, in: tracks)
            let inset = min(16, clipHeight(tracks[index]) * 0.24)
            return y >= top + inset && y <= top + clipHeight(tracks[index]) - inset
        }
        let target: TimelineLayerDropTarget
        if let existing {
            target = .track(tracks[existing].id)
        } else {
            let proposed = tracks.indices.first { index in
                y < rowTop(index, in: tracks) + clipHeight(tracks[index]) / 2
            } ?? tracks.count
            target = .newTrack(kind: kind, index: Self.clampedInsertion(proposed, kind: kind, in: tracks))
        }
        if target != layerDropTarget { UISelectionFeedbackGenerator().selectionChanged() }
        layerDropTarget = target

        guard var movingGhost = ghost else { return }
        movingGhost.time = snapped
        ghost = movingGhost
        updating = true
        scroll.contentSize.height = max(bounds.height, contentHeight)
        updating = false
        setNeedsDisplay()
    }

    /// The kind of row a dragged clip belongs on. Mirrors `TimelineItem.trackKind`;
    /// the timeline only ever sees the display adapter.
    static func movingTrackKind(_ clip: TimelineDisplayClip) -> TimelineTrack.Kind {
        clip.kind
    }

    // MARK: - Track headers

    /// Track headers are UIKit subviews of the canvas, not children of its
    /// horizontal scroll view. Their names and buttons therefore stay put while
    /// clips, waveforms and thumbnails travel underneath the playhead.
    func updateTrackControls() {
        let liveIDs = Set(tracks.map(\.id))
        for id in trackHeaders.keys.filter({ !liveIDs.contains($0) }) {
            trackHeaders[id]?.removeFromSuperview()
            trackHeaders[id] = nil
        }
        let selectedTrackID = clips.first { $0.id == selectedID }?.placement.trackID
        for track in tracks {
            let model = headerModel(for: track, isSelected: track.id == selectedTrackID)
            let header: TimelineTrackHeaderView
            if let existing = trackHeaders[track.id] {
                header = existing
                if existing.model != model { existing.apply(model) }
            } else {
                header = TimelineTrackHeaderView(trackID: track.id, model: model)
                let id = track.id
                header.onToggleLock = { [weak self] in self?.onToggleTrackLock?(id) }
                header.onToggleVisibility = { [weak self] in self?.onToggleTrackVisibility?(id) }
                header.onToggleMute = { [weak self] in self?.onToggleTrackMute?(id) }
                addSubview(header)
                trackHeaders[track.id] = header
            }
            header.menu = trackMenu(track)
        }
        layoutTrackControls()
        setNeedsLayout(); setNeedsDisplay()
    }

    /// "3 clips · 00:12" — what the row holds and how far it runs, which is the
    /// question a header actually answers.
    private func headerModel(for track: TimelineTrack, isSelected: Bool) -> TimelineTrackHeaderView.Model {
        let count = track.items.count
        let end = track.items.compactMap { try? $0.placement.range.end.seconds }.max() ?? 0
        let clipCount = count == 1
            ? String(localized: "1 clip")
            : String(format: String(localized: "%lld clips"), count)
        return .init(title: track.layerDisplayName,
                     subtitle: "\(clipCount) · \(TimecodeFormatter.string(from: end))",
                     kind: track.kind,
                     isLocked: track.isLocked,
                     isEnabled: track.isEnabled,
                     isAudioMuted: track.isAudioMuted,
                     hasAudioContent: track.hasAudioContent,
                     isSelected: isSelected,
                     labelColor: track.labelColor)
    }

    private func layoutTrackControls() {
        let width = contentLeft
        headerBackdrop.frame = CGRect(x: 0, y: TimelineMetrics.rulerHeight, width: width,
                                      height: max(0, bounds.height - TimelineMetrics.rulerHeight))
        bringSubviewToFront(headerBackdrop)
        for (index, track) in tracks.enumerated() {
            guard let header = trackHeaders[track.id] else { continue }
            let height = clipHeight(track)
            let y = TimelineMetrics.rowsTop + rowTop(index, in: tracks) - scroll.contentOffset.y
            header.isHidden = y + height <= TimelineMetrics.rulerHeight || y >= bounds.height
            header.frame = CGRect(x: 0, y: y, width: width, height: height)
            bringSubviewToFront(header)
        }
    }

    private func trackMenu(_ track: TimelineTrack) -> UIMenu {
        let selectedHeight = track.resolvedHeight
        let heights = TimelineTrackHeightChoice.allCases.map { choice in
            UIAction(title: choice.title, state: choice == selectedHeight ? .on : .off) { [weak self] _ in
                self?.onSetTrackHeight?(track.id, choice)
            }
        }
        let layerColor = UIAction(title: String(localized: "Layer color"), image: UIImage(systemName: "paintpalette")) { [weak self] _ in
            self?.onChooseTrackColor?(track.id)
        }
        var children: [UIMenuElement] = [layerColor, UIMenu(title: String(localized: "Track height"), children: heights)]
        if track.hasAudioContent {
            let selectedWaveform = track.resolvedWaveformSize
            let waveforms = TimelineWaveformSize.allCases.map { choice in
                UIAction(title: choice.title, state: choice == selectedWaveform ? .on : .off) { [weak self] _ in
                    self?.onSetWaveformSize?(track.id, choice)
                }
            }
            children.append(UIMenu(title: String(localized: "Audio waveform size"), children: waveforms))
        }
        return UIMenu(children: children)
    }
}

/// A backdrop that paints but never intercepts. The header column has to be
/// opaque so clips do not show through it, yet a drag that starts over it
/// should still reach the timeline underneath.
final class TimelinePassthroughView: UIView {
    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? { nil }
}

/// Dropping media from the bin.
///
/// The drop lands as its own overlay layer at the second it was released on,
/// which is what someone aiming a clip at a point on the timeline is asking
/// for. Appending to the main track — which packs and ripples, so a position
/// means nothing there — is what the bin's own button and double-click do.
extension TimelineCanvas: UIDropInteractionDelegate {
    func dropInteraction(_ interaction: UIDropInteraction, canHandle session: UIDropSession) -> Bool {
        session.canLoadObjects(ofClass: NSString.self)
    }

    func dropInteraction(_ interaction: UIDropInteraction,
                         sessionDidUpdate session: UIDropSession) -> UIDropProposal {
        guard let time = dropTime(for: session) else {
            setDropPreview(nil)
            return UIDropProposal(operation: .cancel)
        }
        setDropPreview(time)
        return UIDropProposal(operation: .copy)
    }

    func dropInteraction(_ interaction: UIDropInteraction, sessionDidExit session: UIDropSession) {
        setDropPreview(nil)
    }

    func dropInteraction(_ interaction: UIDropInteraction, sessionDidEnd session: UIDropSession) {
        setDropPreview(nil)
    }

    func dropInteraction(_ interaction: UIDropInteraction, performDrop session: UIDropSession) {
        let time = dropTime(for: session) ?? 0
        setDropPreview(nil)
        session.loadObjects(ofClass: NSString.self) { [weak self] items in
            guard let payload = items.first as? String,
                  let assetID = MediaBinEntry.assetID(fromDrag: payload) else { return }
            self?.onDropAsset?(assetID, time)
        }
    }

    /// The second under the pointer, or nil where a drop would mean nothing —
    /// the track headers, which are a control panel, and the ruler, which is
    /// the transport.
    private func dropTime(for session: UIDropSession) -> Double? {
        let point = session.location(in: self)
        guard point.x >= contentLeft, point.y >= TimelineMetrics.rulerHeight else { return nil }
        return max(0, viewport.seconds(at: point.x, duration: duration))
    }
}
