import SwiftUI

struct SceneConsistencyPanel: View {
    @ObservedObject var model: EditorViewModel
    @State private var strength: Float = 75
    @State private var review: [UUID: ShotMatchAdjustment] = [:]
    @State private var included: Set<UUID> = []
    @State private var snapshot: [VideoClip] = []
    @State private var job: Task<Void, Never>?
    @State private var progress = 0
    @State private var message: String?

    private var targets: [VideoClip] {
        model.editableColorClips.filter { $0.id != model.selectedClipID &&
            $0.gradeSettings.withoutSceneMatch.layers.count < AdjustmentLayer.limit }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Scene Consistency").font(AppTypography.bodyEmphasized)
            if let selected = model.selectedClip {
                Label(model.clipTitle(selected), systemImage: "star.fill").lineLimit(2).font(.subheadline)
            }
            Text("The selected clip is the reference. Match exposure, white balance, contrast and saturation across editable shots with a free layer slot.")
                .font(.caption).foregroundStyle(AppColors.textSecondary)
            if job != nil {
                ProgressView(value: Double(progress), total: Double(max(1, targets.count)))
                HStack {
                    Text("Analyzing shots… \(progress)/\(targets.count)").font(.subheadline)
                    Spacer()
                    Button("Cancel") { cancel() }.frame(minHeight: 44)
                }
            } else if review.isEmpty {
                if targets.isEmpty {
                    Text("Add another editable clip to compare shots.").font(.subheadline)
                } else {
                    action("Analyze shots (\(targets.count))") { analyze() }
                }
            } else {
                ColorLayerSlider("Strength", $strength, neutral: 75, editing: { _ in })
                Text("Corrections at full strength").font(AppTypography.sectionLabel)
                ForEach(targets) { clip in
                    if let adjustment = review[clip.id] {
                        Toggle(isOn: Binding(get: { included.contains(clip.id) }, set: { on in
                            if on { included.insert(clip.id) } else { included.remove(clip.id) }
                        })) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(model.clipTitle(clip)).font(.subheadline).lineLimit(1)
                                Text(String(format: "%+.2f EV   ·   Temp %+.0f   ·   Sat %+.0f",
                                            adjustment.exposure, adjustment.temperature, adjustment.saturation))
                                    .font(.caption.monospacedDigit()).foregroundStyle(AppColors.textSecondary)
                            }
                        }.tint(AppColors.accent).frame(minHeight: 52)
                    }
                }
                Text("Each shot gets an editable Scene Match layer. Applying again replaces that correction.")
                    .font(.caption).foregroundStyle(AppColors.textSecondary)
                action("Apply to shots (\(included.count))") { apply() }.disabled(included.isEmpty || strength == 0)
                Button("Discard analysis") { review = [:]; message = nil }.frame(minHeight: 44)
            }
            if let message { Text(message).font(.subheadline).foregroundStyle(AppColors.textSecondary) }
        }
        .disabled(!model.canGrade)
        .onDisappear { cancel() }
    }

    private func action(_ title: LocalizedStringKey, perform: @escaping () -> Void) -> some View {
        Button(action: perform) {
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.black)
                .frame(maxWidth: .infinity, minHeight: 46).background(AppColors.accent, in: RoundedRectangle(cornerRadius: 12))
        }.buttonStyle(.plain)
    }

    private func cancel() { job?.cancel(); job = nil; progress = 0 }

    private func analyze() {
        guard let reference = model.selectedClip, let engine = model.shotMatchEngine(),
              let request = model.shotMatchRequest(for: reference, wholeClip: true, analysisGrade: reference.gradeSettings)
        else { message = String(localized: "Reference media unavailable."); return }
        let shots = targets
        snapshot = model.editableColorClips
        message = nil
        progress = 0
        job = Task {
            defer { if !Task.isCancelled { job = nil } }
            do {
                let profile = try await engine.measure(request).profile
                var results: [UUID: ShotMatchAdjustment] = [:]
                for clip in shots {
                    try Task.checkCancellation()
                    if let shot = model.shotMatchRequest(for: clip, wholeClip: true, analysisGrade: clip.gradeSettings.withoutSceneMatch),
                       let match = try? await engine.match(shot: shot, reference: nil, referenceProfile: profile,
                                                          components: [.exposure, .whiteBalance, .contrast, .saturation], mode: .shot) {
                        results[clip.id] = match.solution.adjustment
                    }
                    progress += 1
                }
                try Task.checkCancellation()
                guard model.editableColorClips == snapshot, reference.id == model.selectedClipID else {
                    message = String(localized: "The scene changed. Analyze again."); return
                }
                review = results
                included = Set(results.keys)
                if shots.count != results.count { message = String(localized: "Skipped \(shots.count - results.count) unreadable shots.") }
            } catch { if !Task.isCancelled { message = error.localizedDescription } }
        }
    }

    private func apply() {
        guard model.editableColorClips == snapshot else {
            review = [:]; message = String(localized: "The scene changed. Analyze again."); return
        }
        var updates: [UUID: [AdjustmentLayer]] = [:]
        for clip in targets where included.contains(clip.id) {
            guard let correction = review[clip.id] else { continue }
            updates[clip.id] = clip.gradeSettings.withoutSceneMatch.layers + [.correction(correction, strength: strength)]
        }
        model.editLayers(updates, label: "Scene Consistency")
        message = String(localized: "Matched \(updates.count) shots. Fine-tune each one in Layers.")
        review = [:]
    }
}
