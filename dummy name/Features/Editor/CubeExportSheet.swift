import SwiftUI
import UniformTypeIdentifiers

/// Freeze the selected subject and its animation values when the sheet opens.
struct CubeExportSnapshot: Identifiable {
    let id = UUID()
    let grade: GradeSettings
    let context: MetalContext
    let isVideo: Bool

    @MainActor init(_ model: some GradingModel) {
        let editor = model as? EditorViewModel
        grade = editor.flatMap { $0.selectedClip?.effectiveGrade(at: $0.playheadTime) } ?? model.settings
        context = model.renderer.metalContext
        isVideo = editor != nil
    }
}

private struct CubeDocument: FileDocument {
    static let type = UTType(filenameExtension: "cube", conformingTo: .data) ?? .data
    static var readableContentTypes: [UTType] { [type] }
    let data: Data
    init(data: Data) { self.data = data }
    init(configuration: ReadConfiguration) throws {
        guard let bytes = configuration.file.regularFileContents else { throw CocoaError(.fileReadCorruptFile) }
        data = bytes
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

struct CubeExportSheet: View {
    let snapshot: CubeExportSnapshot
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store = ProStore.shared
    @State private var size = 33
    @State private var includeLook = true
    @State private var document: CubeDocument?
    @State private var saving = false
    @State private var work: Task<Data, Error>?
    @State private var error: String?
    @State private var paywall: ProFeature?

    private var grade: GradeSettings { snapshot.grade.cubeGrade(includeLook: includeLook) }
    private var requirement: ProFeature? { store.hasPro ? nil : ProAccessPolicy.gradeRequirement(grade) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Label("3D LUT · Rec.709 SDR", systemImage: "cube")
                        .font(AppTypography.bodyEmphasized)
                    Text(snapshot.isVideo
                         ? "Saves the selected clip’s color at the playhead as a single look."
                         : "Saves this photo’s color adjustments as a reusable look.")
                        .font(.subheadline).foregroundStyle(AppColors.textSecondary)
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Grid size").font(AppTypography.sectionLabel)
                        Picker("Grid size", selection: $size) {
                            ForEach(CubeExporter.sizes, id: \.self) { n in Text("\(n)³").tag(n) }
                        }.pickerStyle(.segmented)
                        Text(size == 17 ? "Compact · 130 KB" : size == 33 ? "Recommended · 970 KB" : "Fine detail · 7.4 MB")
                            .font(.caption).foregroundStyle(AppColors.textSecondary)
                    }
                    if (snapshot.grade.advanced?.lutStrength ?? 0) > 0 {
                        Toggle("Include applied look", isOn: $includeLook).tint(AppColors.accent)
                    }
                    Text("Includes global color adjustments, Cinema DNA and fade. Excludes masks, vignette, grain, other spatial effects, noise reduction, relighting and automatic Log or HDR conversion.")
                        .font(.caption).foregroundStyle(AppColors.textSecondary)
                    if let error { Text(error).font(.caption).foregroundStyle(AppColors.warning) }
                }
                .disabled(work != nil)
                .padding(20)
            }
            .safeAreaInset(edge: .bottom) {
                Button(action: export) {
                    HStack {
                        if work != nil { ProgressView().tint(.black) }
                        if requirement != nil { Image(systemName: "lock.fill") }
                        Text(work != nil ? "Preparing LUT…" : requirement == nil ? "Save .cube File" : "Unlock Pro to Export")
                    }
                    .font(.headline).foregroundStyle(.black).frame(maxWidth: .infinity, minHeight: 48)
                    .background(AppColors.accent, in: RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain).disabled(work != nil).padding(.horizontal, 20).padding(.vertical, 10)
            }
            .navigationTitle("Export LUT")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { work?.cancel(); dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
        .presentationDetents([.height(520), .large])
        .paywallSheet($paywall)
        .onDisappear { work?.cancel() }
        .fileExporter(isPresented: $saving, document: document, contentType: CubeDocument.type,
                      defaultFilename: "GradeLab-\(size).cube") { result in
            document = nil
            switch result {
            case .success: dismiss()
            case .failure(let reason): error = reason.localizedDescription
            }
        }
    }

    private func export() {
        if let requirement { paywall = requirement; return }
        error = nil
        let task = Task.detached(priority: .userInitiated) { [grade, size, context = snapshot.context] in
            try CubeExporter.data(grade: grade, size: size, context: context)
        }
        work = task
        Task {
            defer { work = nil }
            do {
                let bytes = try await task.value
                guard !task.isCancelled else { return }
                if let requirement { paywall = requirement; return }
                document = CubeDocument(data: bytes)
                saving = true
            } catch {
                if !task.isCancelled { self.error = error.localizedDescription }
            }
        }
    }
}
