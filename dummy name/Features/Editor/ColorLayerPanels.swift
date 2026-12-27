import SwiftUI

extension EditorViewModel {
    var editableColorClips: [VideoClip] {
        project.timeline.tracks.filter { $0.isEnabled && !$0.isLocked }.flatMap(\.items).compactMap {
            guard case .video(let clip) = $0, clip.placement.isEnabled, !clip.placement.isLocked else { return nil }
            return clip
        }.sorted { $0.placement.timelineStart.seconds < $1.placement.timelineStart.seconds }
    }

    func clipTitle(_ clip: VideoClip) -> String {
        let file = project.assets.first { $0.id == clip.assetID }?.url.deletingPathExtension().lastPathComponent ?? "Clip"
        return String(format: "%.1fs  ·  %@", clip.placement.timelineStart.seconds, file)
    }
}

extension GradingModel {
    /// Sample the selected picture including its current grade. Analysis never
    /// writes to a different clip, or over edits made while the GPU was busy.
    func applyAutoGrade() async -> UUID? {
        guard let subject = gradeSubjectID, canGrade, !isEditingMaskGrade,
              settings.layers.count < AdjustmentLayer.limit else { return nil }
        let base = settings
        guard let source = await cinemaFrame(), !Task.isCancelled,
              let preview = try? LookPreviewRenderer(context: renderer.metalContext,
                                                      colorSpace: ImageDecoder.workingColorSpace) else { return nil }
        let result = await Task.detached(priority: .userInitiated) { () -> AdjustmentLayer? in
            guard let input = preview.makeSourceTexture(from: source, maximumEdge: 360),
                  let frame = preview.render(settings: base, source: input)?.cgImage else { return nil }
            return CinemaDNA.autoGrade(CinemaDNAPanel<Self>.pixels(frame))
        }.value
        guard !Task.isCancelled, let layer = result, gradeSubjectID == subject,
              canGrade, !isEditingMaskGrade, settings == base else { return nil }
        var grade = base
        grade.layers.append(layer)
        setToolGrade(grade, panel: .layers, dragging: false)
        return layer.id
    }
}

struct AdjustmentLayersPanel<Model: GradingModel>: View {
    @ObservedObject var model: Model
    @State private var selection: UUID?
    @State private var grading: Task<Void, Never>?
    @State private var dragging = false
    @State private var deleting: AdjustmentLayer?
    @State private var renaming: AdjustmentLayer?
    @State private var name = ""
    @State private var choosing = false
    @State private var chosen: Set<UUID> = []
    private var editor: EditorViewModel? { model as? EditorViewModel }
    private var layers: [AdjustmentLayer] { model.settings.layers }
    private var targets: [VideoClip] {
        editor?.editableColorClips.filter { $0.gradeSettings.layers.count < AdjustmentLayer.limit } ?? []
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Adjustment Layers").font(AppTypography.bodyEmphasized)
                Spacer()
                if targets.count > 1, let editor {
                    Menu {
                        Button("This clip") { add([]) }
                        Button("Choose clips…") {
                            chosen = editor.selectedClipIDs
                            if let selected = editor.selectedClipID { chosen.insert(selected) }
                            choosing = true
                        }
                        Button("Link all editable clips (\(targets.count))") { add(targets) }
                    } label: { addLabel }
                    .disabled(layers.count >= AdjustmentLayer.limit)
                } else {
                    Button { add([]) } label: { addLabel }.disabled(layers.count >= AdjustmentLayer.limit)
                }
            }
            Button {
                editor?.playback.pause()
                grading = Task {
                    let id = await model.applyAutoGrade()
                    guard !Task.isCancelled else { return }
                    grading = nil
                    if let id { selection = id }
                    else { model.editError = String(localized: "Couldn’t analyze this picture. Choose a visible frame and try again.") }
                }
            } label: {
                HStack {
                    if grading != nil { ProgressView().controlSize(.small) }
                    Label("Auto Grade", systemImage: "wand.and.stars")
                }
                .font(AppTypography.bodyEmphasized)
                .frame(maxWidth: .infinity, minHeight: 44)
                .foregroundStyle(AppColors.accent)
                .background(AppColors.accentMuted, in: RoundedRectangle(cornerRadius: AppCornerRadius.control))
            }
            .buttonStyle(.plain)
            .disabled(grading != nil || layers.count >= AdjustmentLayer.limit || dragging)
            .accessibilityHint("Adds an editable color correction layer")
            if layers.isEmpty {
                Text("Add a layer to adjust the picture without changing the base grade. Layers apply in list order.")
                    .font(.subheadline).foregroundStyle(AppColors.textSecondary)
            }
            let current = layers.first { $0.id == selection } ?? layers.last
            ForEach(layers) { layer in
                HStack(spacing: 0) {
                    Button { var next = layer; next.enabled.toggle(); update(next) } label: {
                        Image(systemName: layer.enabled ? "eye" : "eye.slash").frame(width: 44, height: 46)
                    }.accessibilityLabel(layer.enabled ? "Hide layer" : "Show layer")
                    Button { selection = layer.id } label: {
                        HStack(spacing: 5) {
                            if layer.linked { Image(systemName: "link") }
                            Text(layer.name).lineLimit(1)
                            Spacer()
                            Text("\(Int(layer.opacity))%").font(AppTypography.numeric)
                        }.frame(minHeight: 46).contentShape(Rectangle())
                    }.accessibilityAddTraits(current?.id == layer.id ? .isSelected : [])
                    Menu {
                        Button("Rename", systemImage: "pencil") { name = layer.name; renaming = layer }
                        Button("Move up", systemImage: "arrow.up") { move(layer, -1) }.disabled(layers.first == layer)
                        Button("Move down", systemImage: "arrow.down") { move(layer, 1) }.disabled(layers.last == layer)
                        if layer.linked {
                            Button("Unlink this clip", systemImage: "link.badge.plus") { unlink(layer) }
                        }
                        Button("Delete layer", systemImage: "trash", role: .destructive) { deleting = layer }
                    } label: { Image(systemName: "ellipsis").frame(width: 44, height: 46) }
                    .accessibilityLabel("Layer options")
                }.font(.subheadline).buttonStyle(.plain)
                    .foregroundStyle(layer.enabled ? AppColors.textPrimary : AppColors.textSecondary)
                    .background(current?.id == layer.id ? AppColors.accent.opacity(0.18) : AppColors.surfaceRaised,
                                in: RoundedRectangle(cornerRadius: 10))
            }
            if let current {
                if current.linked {
                    Text("Edits affect all editable copies of this layer. Layer order is local to this clip.")
                        .font(.caption).foregroundStyle(AppColors.textSecondary)
                }
                controls(current).id(current.id).disabled(!current.enabled)
            }
            if layers.count == AdjustmentLayer.limit {
                Text("Six layers per picture. Remove a layer to add another.").font(.caption)
            }
        }.disabled(!model.canGrade || model.isEditingMaskGrade)
        .onDisappear {
            grading?.cancel()
            grading = nil
            if dragging { model.flushGradeHistory() }
        }
        .sheet(isPresented: $choosing) {
            if let editor {
                NavigationStack {
                    List(targets) { clip in
                        Toggle(editor.clipTitle(clip), isOn: Binding(get: { chosen.contains(clip.id) }, set: { on in
                            if on { chosen.insert(clip.id) } else { chosen.remove(clip.id) }
                        })).disabled(clip.id == editor.selectedClipID).tint(AppColors.accent)
                    }
                    .navigationTitle("Link clips")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { choosing = false } }
                        ToolbarItem(placement: .confirmationAction) {
                            let group = targets.filter { chosen.contains($0.id) }
                            Button("Link (\(group.count))") { add(group); choosing = false }.disabled(group.count < 2)
                        }
                    }
                }.preferredColorScheme(.dark).presentationDetents([.medium, .large])
            }
        }
        .alert("Rename layer", isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField("Layer name", text: $name)
            Button("Cancel", role: .cancel) {}
            Button("Save") {
                guard var layer = renaming else { return }
                layer.name = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
                if !layer.name.isEmpty { update(layer) }
            }
        }
        .confirmationDialog("Delete layer?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                            titleVisibility: .visible, presenting: deleting) { layer in
            Button(layer.linked ? "Delete from all linked editable clips" : "Delete layer", role: .destructive) {
                update(layer, remove: true)
            }
        }
    }

    private var addLabel: some View { Label("Add", systemImage: "plus").frame(minHeight: 44) }

    private func controls(_ layer: AdjustmentLayer) -> some View {
        let binding = Binding(get: { layers.first { $0.id == layer.id } ?? layer }, set: { update($0) })
        return VStack(spacing: 10) {
            ColorLayerSlider("Opacity", binding.opacity, neutral: 100, editing: editing)
            ColorLayerSlider("Exposure", binding.exposure, range: -2...2, editing: editing)
            ColorLayerSlider("Contrast", binding.contrast, range: -100...100, editing: editing)
            ColorLayerSlider("Temperature", binding.temperature, range: -100...100, spectrum: .temperature, editing: editing)
            ColorLayerSlider("Tint", binding.tint, range: -100...100, spectrum: .tint, editing: editing)
            ColorLayerSlider("Saturation", binding.saturation, range: -100...100, spectrum: .saturation(), editing: editing)
        }
    }

    private func editing(_ active: Bool) { dragging = active; model.flushGradeHistory() }

    private func write(_ values: [AdjustmentLayer]) {
        var grade = model.settings
        grade.layers = values
        model.setToolGrade(grade, panel: .layers, dragging: dragging)
    }

    private func add(_ clips: [VideoClip]) {
        guard layers.count < AdjustmentLayer.limit else { return }
        let layer = AdjustmentLayer(name: String(localized: "Layer \(layers.count + 1)"), linked: clips.count > 1)
        if let editor, layer.linked {
            editor.editLayers(Dictionary(uniqueKeysWithValues: clips.map { ($0.id, $0.gradeSettings.layers + [layer]) }),
                              label: "Link Adjustment Layer")
        } else { write(layers + [layer]) }
        selection = layer.id
    }

    private func update(_ layer: AdjustmentLayer, remove: Bool = false) {
        func replacing(_ items: [AdjustmentLayer]) -> [AdjustmentLayer] {
            items.compactMap { $0.id == layer.id ? (remove ? nil : layer) : $0 }
        }
        if layer.linked, let editor {
            let linked = editor.editableColorClips.filter { $0.gradeSettings.layers.contains { $0.id == layer.id && $0.linked } }
            editor.editLayers(Dictionary(uniqueKeysWithValues: linked.map { ($0.id, replacing($0.gradeSettings.layers)) }),
                              label: "Adjustment Layer", dragging: dragging)
        } else { write(replacing(layers)) }
    }

    private func move(_ layer: AdjustmentLayer, _ step: Int) {
        var items = layers
        guard let i = items.firstIndex(of: layer), items.indices.contains(i + step) else { return }
        items.swapAt(i, i + step)
        write(items)
    }

    private func unlink(_ layer: AdjustmentLayer) {
        let copy = layer.detached()
        write(layers.map { $0.id == layer.id ? copy : $0 })
        selection = copy.id
    }
}

struct ColorLayerSlider: View {
    let title: String
    let value: Binding<Float>
    let range: ClosedRange<Float>
    let neutral: Float
    let spectrum: SliderSpectrum?
    let editing: (Bool) -> Void

    init(_ title: String.LocalizationValue, _ value: Binding<Float>, range: ClosedRange<Float> = 0...100,
         neutral: Float = 0, spectrum: SliderSpectrum? = nil, editing: @escaping (Bool) -> Void) {
        self.title = String(localized: title)
        self.value = value
        self.range = range
        self.neutral = neutral
        self.spectrum = spectrum
        self.editing = editing
    }

    var body: some View {
        AdjustmentSlider(value: value, title: title, range: range, step: range.upperBound == 2 ? 0.01 : 1,
                         neutralValue: neutral, spectrum: spectrum, onEditingChanged: editing) { number in
            if range.lowerBound == 0 { return "\(Int(number.rounded()))%" }
            return AdjustmentValueFormatters.signed(fractionDigits: range.upperBound == 2 ? 2 : 0)(number)
        }
    }
}

struct FilmLabPanel<Model: GradingModel>: View {
    @ObservedObject var model: Model
    @State private var dragging = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Film Lab").font(AppTypography.bodyEmphasized)
                Spacer()
                Button(role: .destructive) { write(nil) } label: {
                    Text("Remove")
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.removal)
                .disabled(model.settings.filmPrint == nil)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 9) {
                    ForEach(FilmStock.allCases, id: \.self) { stock in
                        let active = model.settings.filmPrint?.stock == stock
                        Button { if !active { write(stock.recipe) } } label: {
                            VStack(alignment: .leading, spacing: 7) {
                                LinearGradient(colors: colors(stock), startPoint: .leading, endPoint: .trailing)
                                    .frame(height: 32).clipShape(RoundedRectangle(cornerRadius: 6))
                                Text(stock.title).font(.caption.weight(.medium)).lineLimit(1).minimumScaleFactor(0.75)
                            }.frame(width: 108).padding(9)
                                .background(AppColors.surfaceRaised, in: RoundedRectangle(cornerRadius: 12))
                                .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(active ? AppColors.accent : .clear, lineWidth: 2))
                        }.buttonStyle(.plain).accessibilityAddTraits(active ? .isSelected : [])
                    }
                }
            }
            if let film = model.settings.filmPrint {
                let value = Binding(get: { model.settings.filmPrint ?? film }, set: { write($0) })
                let recipe = film.stock.recipe
                Text(film.stock.title).font(AppTypography.sectionLabel)
                ColorLayerSlider("Mix", value.mix, neutral: 100, editing: editing)
                ColorLayerSlider("Fade", value.fade, neutral: recipe.fade, editing: editing)
                ProPanelNotice(feature: .filmEffects)
                ColorLayerSlider("Grain", value.grain, neutral: recipe.grain, editing: editing)
                ColorLayerSlider("Bloom", value.bloom, neutral: recipe.bloom, editing: editing)
                ColorLayerSlider("Halation", value.halation, neutral: recipe.halation, editing: editing)
                Button("Reset stock") { write(recipe) }.frame(minHeight: 44).disabled(film == recipe)
            } else {
                Text("Choose a stock, then tune the color and texture. Your original grade stays editable.")
                    .font(.subheadline).foregroundStyle(AppColors.textSecondary)
            }
        }.disabled(!model.canGrade || model.isEditingMaskGrade)
        .onDisappear { if dragging { model.flushGradeHistory() } }
    }

    private func editing(_ active: Bool) { dragging = active; model.flushGradeHistory() }

    private func write(_ film: FilmPrint?) {
        var grade = model.settings
        grade.filmPrint = film
        model.setToolGrade(grade, panel: .filmLab, dragging: dragging)
    }

    private func colors(_ stock: FilmStock) -> [Color] {
        let values: [Int]
        switch stock {
        case .daylight: values = [0x183e40, 0xbd834d, 0xffe8aa]
        case .tungsten: values = [0x102645, 0x467796, 0xf69663]
        case .pastel: values = [0x587273, 0xd8aaaa, 0xffecd8]
        case .chrome: values = [0x081d35, 0x168588, 0xffca52]
        case .mono: values = [0x151515, 0x848484, 0xececec]
        }
        return values.map { Color(red: Double($0 >> 16) / 255, green: Double($0 >> 8 & 255) / 255, blue: Double($0 & 255) / 255) }
    }
}
