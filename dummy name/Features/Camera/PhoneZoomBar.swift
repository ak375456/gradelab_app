#if !targetEnvironment(macCatalyst)
import SwiftUI

/// Keep real optical stops, then fill available slots with supported digital presets
/// on the current lens. Dragging always adjusts the active lens, even during a take.
struct PhoneZoomBar: View {
    @ObservedObject var model: CameraViewModel
    let openLenses: () -> Void
    let dismiss: () -> Void
    @GestureState private var touching = false
    @State private var start: Double?
    @State private var interaction = 0

    private struct TimerKey: Equatable {
        let touching: Bool
        let interaction: Int
        let zoom: Double
    }

    static func stops(_ optical: [CameraZoomStop], lens: CameraLens, range: ClosedRange<Double>,
                      current: Double, capacity: Int) -> [CameraZoomStop] {
        var stops = optical
        for display in [current, 3, 5] where stops.count < capacity {
            let factor = display / lens.baseZoom
            if range.contains(factor), !stops.contains(where: { abs($0.display - display) < 0.05 }) {
                stops.append(CameraZoomStop(lensID: lens.id, factor: factor, display: display))
            }
        }
        return stops.sorted { $0.display < $1.display }
    }

    var body: some View {
        HStack(spacing: 0) {
            Button(action: openLenses) {
                Image(systemName: "camera.rotate").frame(width: 44, height: 48).contentShape(Rectangle())
            }.buttonStyle(.plain).disabled(!model.canConfigure).accessibilityLabel("Choose camera lens")
            if let config = model.configuration, let lens = model.currentLens {
                GeometryReader { geometry in
                    let stops = Self.stops(model.zoomStops, lens: lens, range: config.zoomRange,
                                           current: model.displayedZoom, capacity: max(1, Int(geometry.size.width / 44)))
                    HStack(spacing: 0) {
                        ForEach(stops) { stop in
                            let active = abs(stop.display - model.displayedZoom) < 0.05
                            let enabled = model.canZoom && (!model.isRecording || stop.lensID == config.lensID)
                            VStack(spacing: 5) {
                                Text(active ? CameraGeometry.zoomLabel(model.displayedZoom) : stop.label)
                                    .font(.system(size: 13, weight: .semibold)).monospacedDigit()
                                    .lineLimit(1).minimumScaleFactor(0.7)
                                    .foregroundStyle(active ? AppColors.background : AppColors.textPrimary)
                                    .padding(.horizontal, 5).frame(minWidth: 38, minHeight: 26)
                                    .background(active ? AppColors.accent : .clear, in: Capsule())
                                HStack(spacing: 0) {
                                    ForEach(0..<7, id: \.self) { tick in
                                        Rectangle().fill(tick == 3 && active ? AppColors.accent : AppColors.border)
                                            .frame(width: tick == 3 ? 2 : 1, height: tick == 3 ? 12 : 7)
                                            .frame(maxWidth: .infinity)
                                    }
                                }
                            }.frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
                            .opacity(enabled ? 1 : 0.4)
                            .accessibilityElement(children: .ignore)
                            .accessibilityLabel("Zoom to \(stop.label)")
                            .accessibilityAddTraits(.isButton)
                            .accessibilityAddTraits(active ? .isSelected : [])
                            .accessibilityAction { select(stop) }
                            .disabled(!enabled)
                        }
                    }
                    .contentShape(Rectangle())
                    // One gesture distinguishes a preset tap from a scrub. Releasing a drag
                    // over another preset must not trigger an additional lens change.
                    .gesture(DragGesture(minimumDistance: 0)
                        .updating($touching) { _, held, _ in held = true }
                        .onChanged { value in
                            guard model.canZoom, abs(value.translation.width) >= 5 || start != nil else { return }
                            if start == nil { start = model.displayedZoom }
                            let display = (start ?? model.displayedZoom) + value.translation.width / 70
                            model.setZoom((display * 10).rounded() / (10 * lens.baseZoom), gesture: true)
                        }
                        .onEnded { value in
                            defer { finishGesture() }
                            guard start == nil, abs(value.translation.height) < 12,
                                  geometry.size.width > 0, !stops.isEmpty else { return }
                            let fraction = value.startLocation.x / geometry.size.width
                            let index = min(stops.count - 1, max(0, Int(fraction * CGFloat(stops.count))))
                            select(stops[index])
                        })
                    .accessibilityElement(children: .contain)
                    .accessibilityLabel("Camera zoom. Current \(CameraGeometry.zoomLabel(model.displayedZoom))")
                    .accessibilityAdjustableAction { direction in
                        interaction += 1
                        model.setZoom(model.zoomFactor + (direction == .increment ? 0.1 : -0.1) / lens.baseZoom)
                    }
                }
            }
        }
        .frame(height: 52)
        .task(id: TimerKey(touching: touching, interaction: interaction, zoom: model.displayedZoom)) {
            guard !touching else { return }
            do { try await Task.sleep(for: .seconds(2)) } catch { return }
            if !Task.isCancelled { dismiss() }
        }
        .onChange(of: touching) { _, held in if !held { finishGesture() } }
        .onDisappear { finishGesture() }
    }

    private func select(_ stop: CameraZoomStop) {
        guard model.canZoom, !model.isRecording || model.configuration?.lensID == stop.lensID else { return }
        interaction += 1
        model.selectZoom(stop)
    }

    private func finishGesture() {
        if start != nil {
            start = nil
            model.endZoomGesture()
        }
    }
}
#endif
