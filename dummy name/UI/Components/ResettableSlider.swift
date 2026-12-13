import SwiftUI

/// Every slider in the app behaves the same way: double-tap resets it to its default.
///
/// `AdjustmentSlider` (the grading controls) implements the same gesture against its own
/// neutral detent; this covers the plain `Slider`s everywhere else so the rule has no gaps.
struct ResettableSlider: View {
    @Binding var value: Double
    let range: ClosedRange<Double>
    /// Where a double tap sends the value. Ignored when `onReset` is supplied.
    var resetValue: Double
    var label: String
    var onEditingChanged: (Bool) -> Void = { _ in }
    /// Lets a caller route the reset through its own rules — the keyframe rows use this so a
    /// reset on an animated property writes a keyframe instead of the base value.
    var onReset: (() -> Void)?
    var snapPoints: [Double] = []

    @State private var resetFeedback = 0

    var body: some View {
        let binding = Binding<Double>(get: { value }, set: {
            value = SliderSnap.value($0, in: range, points: snapPoints)
        })
        let slider = Slider(value: binding, in: range, onEditingChanged: onEditingChanged)
            .accessibilityLabel(label)
            .accessibilityHint("Double tap to reset")
            .accessibilityAction(named: Text("Reset \(label)"), reset)
            .sensoryFeedback(.impact(weight: .light, intensity: 0.65), trigger: resetFeedback)
            .sensoryFeedback(.selection, trigger: snapPoints.first { abs(value - $0) < 0.0005 })

        if AppPlatform.isMac {
            slider.highPriorityGesture(TapGesture(count: 2).onEnded(reset))
        } else {
            slider.overlay {
                SliderGestureSurface(onEditingChanged: onEditingChanged, onMove: { x, width in
                    // Use the center of the thumb at either end of the native track.
                    let inset = min(15, width / 2)
                    let fraction = min(1, max(0, (x - inset) / max(1, width - 2 * inset)))
                    binding.wrappedValue = range.lowerBound + Double(fraction) * (range.upperBound - range.lowerBound)
                }, onReset: reset)
            }
        }
    }

    private func reset() {
        if let onReset { onReset() }
        else { value = min(range.upperBound, max(range.lowerBound, resetValue)) }
        resetFeedback += 1
    }
}
