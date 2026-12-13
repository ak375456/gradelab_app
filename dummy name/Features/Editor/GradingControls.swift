import SwiftUI
import UIKit

/// The Color tab: the panel strip and the eight tools behind it.
///
/// Lifted out of `EditorView` unchanged so the still-image editor can present
/// the same tools rather than a second interface that happens to look similar.
/// A photograph and a video clip are graded by the identical controls, writing
/// into the identical `GradeSettings`; the only difference between the two
/// editors is what surrounds this view.
struct GradingControls<Model: GradingModel>: View {
    @ObservedObject var model: Model
    /// Opens the "Save Grade as Preset" sheet, which the host presents.
    var onSaveGrade: () -> Void = {}
    @Binding private var scrollPosition: ScrollPosition
    var usesCompactLayout: Bool
    var isExpanded: Bool
    var onToggleExpanded: (() -> Void)?

    @State private var balanceTone = 1
    @State private var selectedParameter: GradeParameter = .exposure
    @State private var showsKeyframeHelp = false

    init(model: Model, onSaveGrade: @escaping () -> Void = {},
         scrollPosition: Binding<ScrollPosition> = .constant(ScrollPosition(y: 0)),
         usesCompactLayout: Bool = false, isExpanded: Bool = false,
         onToggleExpanded: (() -> Void)? = nil) {
        self.model = model
        self.onSaveGrade = onSaveGrade
        self._scrollPosition = scrollPosition
        self.usesCompactLayout = usesCompactLayout
        self.isExpanded = isExpanded
        self.onToggleExpanded = onToggleExpanded
    }

    var body: some View {
        VStack(spacing: 0) {
            if let name = model.editingMaskName { maskContextBar(name) }
            if usesCompactLayout { compactToolBar }
            else { classicPanelStrip }
            ScrollView {
                VStack(spacing: usesCompactLayout ? 12 : 20) {
                    // The keyframe hint and the "playhead is outside the clip"
                    // notice, shown above whichever tool offers animation. The
                    // two mask tools carry their own.
                    if ![.mask, .masks, .skin, .palette, .layers, .scene, .filmLab, .cinemaDNA].contains(model.selectedPanel) {
                        GradeKeyframeHeader(model: model, isCompact: usesCompactLayout)
                    }
                    switch model.selectedPanel {
                    case .light, .color: lightControls
                    case .layers: AdjustmentLayersPanel(model: model).id(model.gradeSubjectID)
                    case .filmLab: FilmLabPanel(model: model).id(model.gradeSubjectID)
                    case .scene:
                        if let editor = model as? EditorViewModel {
                            SceneConsistencyPanel(model: editor).id(editor.selectedClipID)
                        }
                    case .skin, .palette:
                        SelectiveColorPanel(model: model).id(model.gradeSubjectID)
                    case .cinemaDNA:
                        CinemaDNAPanel(model: model, onSaveGrade: onSaveGrade).id(model.gradeSubjectID)
                    case .balance:
                        Picker("Tonal range", selection: $balanceTone) {
                            Text("Shadows").tag(0)
                            Text("Midtones").tag(1)
                            Text("Highlights").tag(2)
                        }.pickerStyle(.segmented)
                        ForEach(GradeParameter.balance[balanceTone]) { axis in
                            if let property = AnimatableProperty.light(axis) {
                                GradeSlider(model: model, property: property, title: axis.title,
                                            range: axis.range, step: axis.step,
                                            valueFormatter: AdjustmentValueFormatters.signed(fractionDigits: 0))
                            }
                        }
                    case .curves: CurvesPanel(model: model, usesCompactLayout: usesCompactLayout, isExpanded: isExpanded)
                    case .warper: ColorWarperPanel(model: model)
                    case .noise: NoiseReductionPanel(model: model)
                    case .relight:
                        // A timeline tool, like Match: `availablePanels`
                        // keeps it out of the still editor.
                        if let editor = model as? EditorViewModel {
                            RelightPanel(model: editor)
                        }
                    case .hsl: HSLPanel(model: model)
                    case .wheels: WheelsPanel(model: model)
                    case .match:
                        // A match needs a timeline to pick a reference clip from
                        // and a clip to write its record onto, neither of which a
                        // photograph has. `availablePanels` already keeps the tool
                        // out of the still editor, so this is the belt to that
                        // brace rather than a case anyone reaches.
                        if let editor = model as? EditorViewModel {
                            ShotMatchPanel(model: editor)
                        }
                    case .mask: GradeMaskPanel(model: model)
                    case .masks:
                        if let editor = model as? EditorViewModel {
                            MaskPanel(model: editor)
                        }
                    case .lut: LUTPanel(model: model, onSaveGrade: onSaveGrade)
                    case .vignette:
                        vignette(String(localized: "Amount"), .gradeVignette, -100...100, 0)
                        vignette(String(localized: "Midpoint"), .gradeVignetteMidpoint, 0...100, 50)
                        vignette(String(localized: "Feather"), .gradeVignetteFeather, 0...100, 70)
                    case .effects: FilmEffectsPanel(model: model)
                    }
                }.padding(.horizontal, 20).padding(.top, usesCompactLayout ? 12 : 0).padding(.bottom, 24)
            }
            .scrollPosition($scrollPosition)
            .scrollIndicators(.visible)
        }
        .onChange(of: model.selectedPanel, initial: true) { _, panel in
            selectedParameter = panel == .color ? .temperature : .exposure
        }
        .sheet(isPresented: $showsKeyframeHelp) { KeyframeHelp() }
    }

    private var classicPanelStrip: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal) {
                HStack(spacing: 4) {
                    ForEach(model.availablePanels) { panel in
                        Button { model.selectedPanel = panel } label: {
                            VStack(spacing: 3) {
                                Image(systemName: panel.symbol).font(.system(size: 14))
                                    // Says the tool holds animation. The
                                    // diamonds inside it say which parameter.
                                    .overlay(alignment: .topTrailing) {
                                        GradeAnimationDot(model: model, panel: panel).offset(x: 5, y: -1)
                                    }
                                Text(panel.title).font(.caption.weight(.medium))
                                    .lineLimit(1).minimumScaleFactor(0.8)
                            }.frame(width: panel == .cinemaDNA ? 86 : panel == .filmLab ? 72 : 58, height: 44)
                                .foregroundStyle(model.selectedPanel == panel ? AppColors.textPrimary : AppColors.textSecondary)
                                .background(model.selectedPanel == panel ? AppColors.surfaceRaised : .clear, in: RoundedRectangle(cornerRadius: 12))
                                // The whole 58x44 tile takes the click. An
                                // unselected tab's background is `.clear`,
                                // which SwiftUI does not hit-test, so without
                                // this only the glyph and the word themselves
                                // answered — a pointer a pixel off either one
                                // hit nothing at all.
                                .contentShape(RoundedRectangle(cornerRadius: 12))
                        }.buttonStyle(.plain).accessibilityAddTraits(model.selectedPanel == panel ? .isSelected : [])
                            .id(panel.id)
                    }
                }.padding(.horizontal, 12)
            }.frame(height: 44).scrollIndicators(.hidden)
            .onChange(of: model.selectedPanel, initial: true) { _, panel in
                proxy.scrollTo(panel.id, anchor: .center)
            }
        }
    }

    @ViewBuilder
    private var lightControls: some View {
        // A Mac window has the height to show every slider in
        // the group at once, which is how a desktop grading
        // panel reads: Temperature, Tint, Saturation and
        // Vibrance together, not one at a time behind a chip.
        // Phone and iPad keep the chips — there the picture
        // would lose the room.
        if AppPlatform.isMac && !usesCompactLayout {
            ForEach(model.visibleParameters) { parameter in
                if let property = AnimatableProperty.light(parameter) {
                    GradeSlider(model: model, property: property,
                                title: parameter.title,
                                range: parameter.range, step: parameter.step,
                                valueFormatter: AdjustmentValueFormatters.signed(
                                    fractionDigits: parameter == .exposure ? 2 : 0))
                }
            }
        } else {
            if !usesCompactLayout { parameterStrip }

            if let property = AnimatableProperty.light(selectedParameter) {
                GradeSlider(model: model, property: property, title: selectedParameter.title,
                            range: selectedParameter.range, step: selectedParameter.step,
                            valueFormatter: AdjustmentValueFormatters.signed(
                                fractionDigits: selectedParameter == .exposure ? 2 : 0))
            }
        }
    }

    private var parameterStrip: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(model.visibleParameters) { parameter in
                    Button { selectedParameter = parameter } label: {
                        HStack(spacing: 5) {
                            Text(parameter.title).font(.subheadline)
                            // One chip is visible at a time, so
                            // without this an animating exposure
                            // is hidden behind whichever
                            // parameter is open.
                            if let property = AnimatableProperty.light(parameter),
                               model.keyframeHost?.keyframeState(property) != .off,
                               model.keyframeHost != nil {
                                Circle().fill(AppColors.accent).frame(width: 5, height: 5)
                            }
                        }
                        .padding(.horizontal, 14).frame(height: 40)
                        .background(selectedParameter == parameter ? AppColors.surfaceRaised : .clear, in: Capsule())
                        // Same reason as the panel strip: an
                        // unselected chip is clear, so the
                        // whole capsule has to be asked for.
                        .contentShape(Capsule())
                    }.foregroundStyle(selectedParameter == parameter ? AppColors.textPrimary : AppColors.textSecondary)
                }
            }
        }.frame(height: 44).scrollIndicators(.hidden)
    }

    /// One row replaces the tool strip and parameter strip. The controls below
    /// remain the same grade bindings, numeric entry and keyframe lanes.
    private var compactToolBar: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                compactPanelSelector.fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 0)
                if hasCompactParameterSelector {
                    compactParameterSelector.fixedSize(horizontal: true, vertical: false)
                }
                compactExpandButton
            }
            // Long translations and larger text get a second row rather than
            // hiding the active adjustment behind a truncated label.
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    compactPanelSelector
                    Spacer(minLength: 0)
                    compactExpandButton
                }
                if hasCompactParameterSelector {
                    HStack { compactParameterSelector; Spacer(minLength: 0) }
                }
            }
        }
        .foregroundStyle(AppColors.textPrimary)
        .padding(.leading, 12).padding(.trailing, 4)
        .background(AppColors.surface)
        .overlay(alignment: .bottom) { AppDivider() }
    }

    private var hasCompactParameterSelector: Bool {
        [.light, .color].contains(model.selectedPanel)
    }

    private var compactPanelSelector: some View {
        let appearance = model.selectedPanel.compactAppearance
        return Menu {
            Picker("Color tool", selection: $model.selectedPanel) {
                ForEach(model.availablePanels) { panel in
                    Label { Text(panel.title) } icon: { panel.compactAppearance.menuIcon }
                        .tag(panel)
                }
            }.pickerStyle(.inline)
            if model.keyframeHost != nil {
                Divider()
                Button("How keyframes work", systemImage: "diamond") { showsKeyframeHelp = true }
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: appearance.symbol).font(.callout)
                    .foregroundStyle(appearance.tint)
                    .frame(width: 28, height: 28)
                    .background(appearance.tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 8))
                    .overlay(alignment: .topTrailing) {
                        GradeAnimationDot(model: model, panel: model.selectedPanel).offset(x: 3, y: -2)
                    }
                Text(model.selectedPanel.title).font(AppTypography.bodyEmphasized).lineLimit(2)
                Image(systemName: "chevron.down").font(.caption2.weight(.semibold))
                    .foregroundStyle(AppColors.textSecondary)
            }
            .frame(minHeight: 44).contentShape(Rectangle())
        }
        .accessibilityLabel("Color tool")
        .accessibilityValue(model.selectedPanel.title)
        .accessibilityIdentifier("color.toolSelector")
    }

    private var compactParameterSelector: some View {
        let appearance = selectedParameter.compactAppearance
        return Menu {
            Picker("Adjustment", selection: $selectedParameter) {
                ForEach(model.visibleParameters) { parameter in
                    Label { Text(parameter.title) } icon: { parameter.compactAppearance.menuIcon }
                        .tag(parameter)
                }
            }.pickerStyle(.inline)
        } label: {
            HStack(spacing: 6) {
                Image(systemName: appearance.symbol).font(.callout)
                    .foregroundStyle(appearance.tint)
                Text(selectedParameter.title).font(AppTypography.callout.weight(.medium)).lineLimit(2)
                Image(systemName: "chevron.down").font(.caption2.weight(.semibold))
                    .foregroundStyle(AppColors.textSecondary)
            }
            .padding(.horizontal, 8)
            .frame(minHeight: 44).contentShape(Rectangle())
        }
        .accessibilityLabel("Choose adjustment")
        .accessibilityValue(selectedParameter.title)
        .accessibilityIdentifier("color.adjustmentSelector")
    }

    @ViewBuilder
    private var compactExpandButton: some View {
        if let onToggleExpanded {
            Button(action: onToggleExpanded) {
                Image(systemName: isExpanded ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(isExpanded ? "Restore Color workspace" : "Expand Color controls")
            .accessibilityHint("Drag the divider to fine-tune the preview and tool area")
        }
    }

    /// The context indicator. Deliberately unmissable and always in the same
    /// place: the Color controls look identical in both contexts, so this bar is
    /// the only thing that says an exposure change is going to land on one face
    /// rather than on the whole clip.
    @ViewBuilder
    private func maskContextBar(_ name: String) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "circle.dashed.inset.filled")
                .font(.caption)
            Text("Editing \(name)")
                .font(.caption.weight(.semibold))
                .lineLimit(1)
            Spacer(minLength: 8)
            if let editor = model as? EditorViewModel {
                Button("Global") { editor.selectMask(nil) }
                    .font(.caption.weight(.semibold))
                    .buttonStyle(.plain)
                    .foregroundStyle(AppColors.textPrimary)
                    .padding(.horizontal, 10)
                    .frame(height: 28)
                    .background(AppColors.surfaceRaised, in: Capsule())
                    .accessibilityHint("Return to grading the whole clip")
            }
        }
        .foregroundStyle(AppColors.accent)
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity)
        .background(AppColors.accentMuted)
        .overlay(alignment: .bottom) { Rectangle().fill(AppColors.accent.opacity(0.35)).frame(height: 1) }
    }

    private func vignette(
        _ title: String, _ property: AnimatableProperty,
        _ range: ClosedRange<Float>, _ neutral: Float
    ) -> some View {
        GradeSlider(model: model, property: property, title: title, range: range,
                    neutral: neutral, valueFormatter: AdjustmentValueFormatters.signed())
    }
}

/// Local grading window. Sliders use source-relative percentages so the values
/// stay understandable and remain identical at every preview/export size.
private struct GradeMaskPanel<Model: GradingModel>: View {
    @ObservedObject var model: Model
    @State private var activeProperty: AnimatableProperty?
    @State private var selectedKeyframe: TimelineTime?
    @State private var keyframeHelp = false
    @State private var confirmsRemoveAll = false

    private let localMaskProperties: [(AnimatableProperty, ClosedRange<Double>, Double, String)] = [
        (.localMaskPositionX, 0...1, 100, "%"),
        (.localMaskPositionY, 0...1, 100, "%"),
        (.localMaskWidth, 0.01...2, 100, "%"),
        (.localMaskHeight, 0.01...2, 100, "%"),
        (.localMaskRotation, -180...180, 1, "°"),
        (.localMaskFeather, 0...1, 100, "%"),
        (.localMaskOpacity, 0...1, 100, "%")
    ]

    var body: some View {
        VStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 5) {
                Toggle("Use grading mask", isOn: model.gradeMaskBinding(\.isEnabled))
                    .tint(AppColors.accent)
                Text(model.gradeMask.isEnabled
                     ? "Only the area marked on the picture receives your colour adjustments."
                     : "Turn this on to limit colour adjustments to one area.")
                    .font(.caption2)
                    .foregroundStyle(AppColors.textSecondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if !model.settings.hasCreativeChangeIgnoringMask {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "info.circle.fill")
                        .foregroundStyle(AppColors.accent)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("The mask is ready, but the grade is neutral.")
                            .font(.caption.weight(.semibold))
                        Text("Open Light or Color and move a slider to see the masked result.")
                            .font(.caption2)
                            .foregroundStyle(AppColors.textSecondary)
                    }
                    Spacer(minLength: 0)
                    Button("Light") { model.selectedPanel = .light }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(AppColors.accent)
                        .frame(minWidth: 44, minHeight: 44)
                }
                .padding(12)
                .appSurface(fill: AppColors.accentMuted, border: AppColors.accent.opacity(0.30))
            }

            Picker("Shape", selection: model.gradeMaskBinding(\.shape)) {
                ForEach(GradeMaskShape.allCases) { shape in
                    Text(shape.title).tag(shape)
                }
            }
            .pickerStyle(.segmented)

            VStack(alignment: .leading, spacing: 8) {
                Text("Apply grade")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(AppColors.textSecondary)
                Picker("Apply grade", selection: model.gradeMaskBinding(\.isInverted)) {
                    Text("Inside shape").tag(false)
                    Text("Outside shape").tag(true)
                }
                .pickerStyle(.segmented)
            }

            HStack {
                Text(model.gradeMask.shape == .linear
                     ? "Drag the gradient on the picture; Rotation changes its direction."
                     : "Drag the shape on the picture to position it.")
                    .font(.caption2)
                    .foregroundStyle(AppColors.textSecondary)
                Spacer(minLength: 8)
                Button("Center") {
                    if let editor = model as? EditorViewModel {
                        editor.setAnimatableValue(.localMaskPositionX, .number(0.5))
                        editor.setAnimatableValue(.localMaskPositionY, .number(0.5))
                    } else {
                        model.gradeMaskBinding(\.centerX).wrappedValue = 50
                        model.gradeMaskBinding(\.centerY).wrappedValue = 50
                    }
                    model.flushGradeHistory()
                }
                .font(.caption.weight(.semibold))
                .frame(minHeight: 44)
            }

            if let editor = model as? EditorViewModel {
                KeyframeSectionHeader(model: editor, help: $keyframeHelp,
                                      confirmsRemoveAll: $confirmsRemoveAll)
                ForEach(localMaskProperties, id: \.0) { property, range, scale, suffix in
                    if model.gradeMask.shape != .linear
                        || (property != .localMaskWidth && property != .localMaskHeight) {
                        KeyframePropertyRow(model: editor, property: property, range: range,
                                            activeProperty: $activeProperty,
                                            selectedKeyframe: $selectedKeyframe,
                                            displayScale: scale, suffix: suffix)
                    }
                }
            } else {
                maskAdjustment(String(localized: "Position X"), \.centerX, 0...100, 50)
                maskAdjustment(String(localized: "Position Y"), \.centerY, 0...100, 50)
                if model.gradeMask.shape != .linear {
                    maskAdjustment(String(localized: "Width"), \.width, 1...200, 60)
                    maskAdjustment(String(localized: "Height"), \.height, 1...200, 40)
                }
                maskAdjustment(String(localized: "Rotation"), \.rotation, -180...180, 0, suffix: "°")
                maskAdjustment(String(localized: "Feather"), \.feather, 0...100, 25)
                maskAdjustment(String(localized: "Opacity"), \.opacity, 0...100, 100)
            }

            Text("Tip: on a layered timeline, select the top visible clip. A clip above the selected one can hide its colour change.")
                .font(.caption2)
                .foregroundStyle(AppColors.textSecondary)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .disabled(!model.canGrade)
        .onChange(of: model.gradeSubjectID) { _, _ in
            activeProperty = nil; selectedKeyframe = nil
        }
        .sheet(isPresented: $keyframeHelp) { KeyframeHelp() }
        .confirmationDialog("Remove all animation from this clip?", isPresented: $confirmsRemoveAll,
                            titleVisibility: .visible) {
            if let editor = model as? EditorViewModel {
                Button("Remove All Animation", role: .destructive) {
                    editor.removeAllAnimation(); activeProperty = nil; selectedKeyframe = nil
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: { Text("Every animated property keeps the value you can see now.") }
    }

    private func maskAdjustment(
        _ title: String,
        _ keyPath: WritableKeyPath<GradeMask, Float>,
        _ range: ClosedRange<Float>,
        _ neutral: Float,
        suffix: String = "%"
    ) -> some View {
        AdjustmentSlider(
            value: model.gradeMaskBinding(keyPath), title: title, range: range,
            step: 1, neutralValue: neutral,
            valueFormatter: { "\(Int($0.rounded()))\(suffix)" }
        )
    }
}

/// The grading actions that are not a slider: copy, paste, reset and save.
/// Shared for the same reason the panels are — both editors offer exactly these.
struct GradeActionsMenu<Model: GradingModel>: View {
    @ObservedObject var model: Model
    var onSaveGrade: () -> Void
    @ObservedObject private var store = ProStore.shared
    @State private var paywallFeature: ProFeature?
    /// Raised when a paste would land on a clip that is already graded. Pasting
    /// silently replaced that work, which is a lot to lose to one menu tap.
    @State private var confirmsPaste = false
    @State private var cube: CubeExportSnapshot?

    var body: some View {
        Menu {
            Button("Copy Grade", systemImage: "doc.on.doc", action: model.copyGrade)
                .disabled(!model.canCopyGrade)
            Button("Paste Grade", systemImage: "doc.on.clipboard") {
                if model.pasteWouldOverwriteGrade { confirmsPaste = true }
                else { model.pasteGrade(.replace) }
            }
                .disabled(!model.canPasteGrade)
            Button("Export LUT", systemImage: "cube") { cube = CubeExportSnapshot(model) }
                .disabled(!model.canGrade || model.isEditingMaskGrade)
            Button("Reset Grade", systemImage: "arrow.counterclockwise", action: model.resetGrade)
                .disabled(!model.canResetGrade)
            Divider()
            // The other exception to preview-free gating: a saved preset is a
            // library entry, not something that reaches a rendered frame.
            Button(store.hasPro ? "Save Grade as Preset" : "Save Grade as Preset (Pro)",
                   systemImage: store.hasPro ? "square.and.arrow.down" : "lock.fill") {
                if store.hasPro { onSaveGrade() } else { paywallFeature = .gradePresets }
            }
            .disabled(!model.canGrade)
        } label: { Image(systemName: "ellipsis").frame(width: 44, height: 44) }
            .accessibilityLabel("Grade options")
            .sheet(item: $cube) { CubeExportSheet(snapshot: $0) }
            .paywallSheet($paywallFeature)
            .confirmationDialog("Already graded", isPresented: $confirmsPaste, titleVisibility: .visible) {
                Button("Add on Top") { model.pasteGrade(.addOnTop) }
                Button("Replace", role: .destructive) { model.pasteGrade(.replace) }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Keep this grade and add the copied one, or replace it?")
            }
    }
}
