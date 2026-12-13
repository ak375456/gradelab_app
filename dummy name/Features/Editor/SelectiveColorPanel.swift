import SwiftUI

struct SelectiveColorPanel<Model: GradingModel>: View {
    @ObservedObject var model: Model
    @State private var samples: [PaletteColor] = []
    @State private var index = 0
    @State private var loading = false
    @State private var request = 0
    @State private var dragging = false

    private var colors: [PaletteColor] {
        let saved = model.settings.palette ?? []
        return Array((saved.isEmpty ? samples : saved).prefix(5))
    }
    private var selected: Int { min(index, max(0, colors.count - 1)) }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if model.selectedPanel == .skin { skin }
            else { palette.task(id: request) { await sampleFrame() } }
        }
        .disabled(!model.canGrade || model.isEditingMaskGrade)
        .onDisappear { if dragging { editing(false) } }
    }

    private func editing(_ active: Bool) {
        dragging = active
        model.flushGradeHistory()
    }

    private var skin: some View {
        let binding = Binding<SkinProtection>(get: { model.settings.skinProtection ?? SkinProtection() }, set: { change in
            var grade = model.settings
            grade.skinProtection = change == SkinProtection() ? nil : change
            model.setToolGrade(grade, panel: .skin, dragging: dragging)
        })
        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Skin Tone Protection").font(AppTypography.bodyEmphasized)
                Spacer()
                Button("Reset") { model.resetSelectiveColor(.skin) }
                    .disabled(model.settings.skinProtection == nil).frame(minHeight: 44)
            }
            slider("Protection", binding.amount, range: 0...100, neutral: 0)
            slider("Skin hue", binding.hue, range: 5...45, neutral: 22,
                   spectrum: .hueRange(5...45), degrees: true)
            slider("Hue range", binding.width, range: 6...36, neutral: 22, degrees: true)
            Text("Raise Protection to restore skin color while keeping the graded brightness. Similar colors in objects can also be protected.")
                .font(.caption).foregroundStyle(AppColors.textSecondary)
        }
    }

    @ViewBuilder private var palette: some View {
        if loading {
            HStack { ProgressView(); Text("Sampling colors…") }.frame(minHeight: 48)
        } else if colors.isEmpty {
            Text("Choose a visible frame to sample its colors.").font(.subheadline)
            Button("Sample Colors") { request += 1 }.frame(minHeight: 44)
        } else {
            let i = selected
            let color = colors[i]
            let original = PaletteColor(color.source)
            let binding = Binding<PaletteColor>(get: {
                colors.indices.contains(i) ? colors[i] : color
            }, set: { value in
                var swatches = colors
                guard swatches.indices.contains(i) else { return }
                swatches[i] = value
                var grade = model.settings
                grade.palette = swatches
                model.setToolGrade(grade, panel: .palette, dragging: dragging)
            })
            HStack(spacing: 6) {
                ForEach(colors.indices, id: \.self) { n in
                    let item = colors[n]
                    Button { index = n } label: {
                        VStack(spacing: 0) {
                            chip(item.source).frame(height: 13)
                            chip(item.target)
                        }.frame(maxWidth: .infinity, minHeight: 50)
                            .clipShape(RoundedRectangle(cornerRadius: 9))
                            .overlay(RoundedRectangle(cornerRadius: 9).strokeBorder(AppColors.border))
                            .padding(3)
                            .overlay(RoundedRectangle(cornerRadius: 12)
                                .strokeBorder(n == i ? AppColors.accent : .clear, lineWidth: 2))
                    }.buttonStyle(.plain)
                        .accessibilityLabel("Color \(n + 1), \(hex(item.source)) to \(hex(item.target))")
                        .accessibilityAddTraits(n == i ? .isSelected : [])
                }
            }
            HStack(spacing: 6) {
                Text(hex(color.source)).foregroundStyle(AppColors.textSecondary)
                Image(systemName: "arrow.right")
                Text(hex(color.target))
                Spacer(minLength: 0)
                Button("Reset") { binding.wrappedValue = original }
                    .disabled(color == original).frame(minHeight: 44)
            }.font(.caption.monospaced())
            slider("Hue", binding.hue, range: 0...360, neutral: original.hue, spectrum: .hue, degrees: true)
            slider("Saturation", binding.saturation, range: 0...100, neutral: original.saturation,
                   spectrum: .saturation(hue: Double(color.hue)))
            slider("Brightness", binding.brightness, range: 0...100, neutral: original.brightness, spectrum: .luminance)
            slider("Range", binding.range, range: 0...100, neutral: 40)
            Text("Pick a swatch to edit similar colors. The top strip shows the original color. Increase Range to include more nearby colors.")
                .font(.caption).foregroundStyle(AppColors.textSecondary)
            Button(model.settings.palette == nil ? "Resample Colors" : "Reset Palette") {
                if model.settings.palette != nil { model.resetSelectiveColor(.palette) }
                request += 1
            }.frame(minHeight: 44)
        }
    }

    private func slider(_ title: String.LocalizationValue, _ value: Binding<Float>, range: ClosedRange<Float>,
                        neutral: Float, spectrum: SliderSpectrum? = nil, degrees: Bool = false) -> some View {
        AdjustmentSlider(value: value, title: String(localized: title), range: range, step: 1,
                         neutralValue: neutral, spectrum: spectrum, onEditingChanged: editing,
                         valueFormatter: { String(Int($0.rounded())) + (degrees ? "°" : "%") })
    }

    private func hex(_ v: SIMD3<Float>) -> String {
        String(format: "#%02X%02X%02X", Int((v.x * 255).rounded()), Int((v.y * 255).rounded()), Int((v.z * 255).rounded()))
    }

    private func chip(_ v: SIMD3<Float>) -> Color {
        Color(red: Double(v.x), green: Double(v.y), blue: Double(v.z))
    }

    private func sampleFrame() async {
        if let saved = model.settings.palette, !saved.isEmpty {
            // Undo can remove the stored grade while the inspector remains on screen.
            samples = saved.map { PaletteColor($0.source) }
            loading = false
            return
        }
        loading = true
        let image = await model.cinemaFrame()?.cgImage
        let result = await Task.detached {
            guard let image else { return [PaletteColor]() }
            return PaletteColor.extract(CinemaDNAPanel<Model>.pixels(image, space: ImageDecoder.workingColorSpace))
        }.value
        guard !Task.isCancelled else { return }
        samples = result
        index = 0
        loading = false
    }
}
