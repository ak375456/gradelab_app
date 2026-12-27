import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct CinemaDNAPanel<Model: GradingModel>: View {
    @ObservedObject var model: Model
    let onSaveGrade: () -> Void
    @ObservedObject private var store = ProStore.shared
    @State private var paywall: ProFeature?
    @State private var photo: PhotosPickerItem?
    @State private var files = false
    @State private var loading = false
    @State private var analysis: Task<Void, Never>?
    @State private var candidate: Candidate?
    @State private var error: String?
    @State private var dragging = false

    private struct Candidate {
        var reference: UIImage
        var preview: UIImage
        var look: CinemaDNA
        var base: GradeSettings
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ProPanelNotice(feature: .cinemaDNA)
            if loading {
                HStack {
                    ProgressView().controlSize(.small)
                    Text("Reading reference…").font(.subheadline)
                    Spacer()
                    Button("Cancel", action: cancel)
                }.frame(minHeight: 44)
            } else if let candidate {
                HStack(spacing: 10) {
                    tile(candidate.preview, "Preview")
                    tile(candidate.reference, "Reference")
                }
                palette(candidate.look)
                HStack {
                    Button("Cancel") { self.candidate = nil }.frame(minHeight: 44)
                    Spacer()
                    Button {
                        guard model.settings == candidate.base else { return }
                        model.setCinemaDNA(candidate.look, dragging: false)
                        self.candidate = nil
                    } label: {
                        Text("Apply Look").font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 24).frame(height: 44)
                            .background(AppColors.accent, in: RoundedRectangle(cornerRadius: 12))
                            .foregroundStyle(.black)
                    }.buttonStyle(.plain)
                }
            } else {
                if let look = model.settings.cinemaDNA {
                    palette(look)
                    slider("Color Match", \.color)
                    slider("Contrast", \.contrast)
                    slider("Atmosphere", \.atmosphere)
                    slider("Protect Skin", \.protectSkin)
                    Text("Reduces changes to skin-like colors, including similar objects.")
                        .font(.caption).foregroundStyle(AppColors.textSecondary)
                    HStack {
                        Button {
                            if store.hasPro { onSaveGrade() } else { paywall = .gradePresets }
                        } label: {
                            Label("Save Look", systemImage: store.hasPro ? "square.and.arrow.down" : "lock.fill")
                                .frame(minHeight: 44)
                        }
                        Spacer()
                        Button("Remove Look", role: .destructive) {
                            model.setCinemaDNA(nil, dragging: false)
                        }.buttonStyle(.removal).frame(minHeight: 44)
                    }.font(.subheadline)
                } else {
                    Text("Choose a film still or photo to match its colors, contrast and atmosphere.")
                        .font(.subheadline).foregroundStyle(AppColors.textSecondary)
                }
                HStack(spacing: 10) {
                    PhotosPicker(selection: $photo, matching: .images) {
                        Label("Choose Photo", systemImage: "photo.on.rectangle")
                            .frame(maxWidth: .infinity, minHeight: 46)
                            .background(AppColors.accent, in: RoundedRectangle(cornerRadius: 12))
                            .foregroundStyle(.black)
                    }
                    Button { files = true } label: {
                        Label("Files", systemImage: "folder").padding(.horizontal, 15)
                            .frame(minHeight: 46)
                            .background(AppColors.surfaceRaised, in: RoundedRectangle(cornerRadius: 12))
                    }
                }.buttonStyle(.plain).font(.subheadline.weight(.medium))
                if let error { Text(error).font(.caption).foregroundStyle(AppColors.warning) }
            }
        }
        .disabled(!model.canGrade)
        .paywallSheet($paywall)
        .onChange(of: photo) { _, item in
            guard let item else { return }
            photo = nil
            analyze { try await item.loadTransferable(type: Data.self) }
        }
        .fileImporter(isPresented: $files, allowedContentTypes: [.image]) { result in
            guard case let .success(url) = result else { return }
            analyze {
                try await Task.detached {
                    let access = url.startAccessingSecurityScopedResource()
                    defer { if access { url.stopAccessingSecurityScopedResource() } }
                    return try Data(contentsOf: url, options: .mappedIfSafe)
                }.value
            }
        }
        .onChange(of: model.settings) { _, _ in candidate = nil }
        .onDisappear {
            cancel()
            candidate = nil
            files = false
            photo = nil
            if dragging { model.flushGradeHistory() }
            dragging = false
        }
    }

    private func slider(_ title: String.LocalizationValue, _ key: WritableKeyPath<CinemaDNA, Float>) -> some View {
        ColorLayerSlider(title, Binding(
            get: { (model.settings.cinemaDNA?[keyPath: key] ?? 0) * 100 },
            set: { percent in
                guard var look = model.settings.cinemaDNA else { return }
                look[keyPath: key] = percent / 100
                model.setCinemaDNA(look, dragging: dragging)
            }
        )) { editing in
            dragging = editing
            model.flushGradeHistory()
        }
    }

    private func tile(_ image: UIImage, _ title: LocalizedStringKey) -> some View {
        VStack(spacing: 5) {
            Color.black.frame(height: 100)
                .overlay(Image(uiImage: image).resizable().scaledToFit())
                .clipShape(RoundedRectangle(cornerRadius: 10))
            Text(title).font(.caption).foregroundStyle(AppColors.textSecondary)
        }
    }

    private func palette(_ look: CinemaDNA) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Reference palette").font(AppTypography.sectionLabel).foregroundStyle(AppColors.textSecondary)
            HStack(spacing: 2) {
                ForEach(look.palette.indices, id: \.self) { i in
                    let p = look.palette[i]
                    Color(red: Double((p >> 16) & 255) / 255, green: Double((p >> 8) & 255) / 255,
                          blue: Double(p & 255) / 255)
                        .accessibilityLabel(String(format: "#%06X", p))
                }
            }.frame(height: 30).clipShape(RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(AppColors.border))
        }
    }

    private func cancel() {
        analysis?.cancel()
        analysis = nil
        loading = false
    }

    private func analyze(_ load: @escaping () async throws -> Data?) {
        cancel()
        error = nil
        loading = true
        let subject = model.gradeSubjectID
        let base = model.settings
        analysis = Task {
            defer { if !Task.isCancelled { loading = false } }
            do {
                guard let source = await model.cinemaFrame(), let data = try await load(),
                      let reference = await Task.detached(operation: { Self.decode(data) }).value
                else { throw AnalysisError.unavailable }
                try Task.checkCancellation()
                let renderer = try LookPreviewRenderer(context: model.renderer.metalContext,
                                                       colorSpace: ImageDecoder.workingColorSpace)
                var grade = base
                grade.cinemaDNA = nil
                let result = await Task.detached { [grade] () -> Candidate? in
                    guard let texture = renderer.makeSourceTexture(from: source, maximumEdge: 480),
                          let frame = renderer.render(settings: grade, source: texture)?.cgImage,
                          let dna = CinemaDNA.match(source: Self.pixels(frame), reference: Self.pixels(reference))
                    else { return nil }
                    var matched = grade
                    matched.cinemaDNA = dna
                    guard let preview = renderer.render(settings: matched, source: texture) else { return nil }
                    return Candidate(reference: UIImage(cgImage: reference), preview: preview, look: dna, base: base)
                }.value
                try Task.checkCancellation()
                guard let result, model.gradeSubjectID == subject, model.settings == base else {
                    throw AnalysisError.unavailable
                }
                candidate = result
            } catch {
                if !Task.isCancelled {
                    self.error = String(localized: "Couldn’t read both pictures. Choose a visible frame and try another image.")
                }
            }
        }
    }

    private enum AnalysisError: Error { case unavailable }

    nonisolated private static func decode(_ data: Data) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 480
        ] as CFDictionary)
    }

    nonisolated static func pixels(_ image: CGImage, space: CGColorSpace? = CGColorSpace(name: CGColorSpace.sRGB)) -> [Int] {
        let w = image.width, h = image.height
        var bytes = [UInt32](repeating: 0, count: w * h)
        let drawn = bytes.withUnsafeMutableBytes { buffer in
            guard let space,
                  let ctx = CGContext(data: buffer.baseAddress, width: w, height: h, bitsPerComponent: 8,
                                      bytesPerRow: w * 4, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue |
                                      CGBitmapInfo.byteOrder32Little.rawValue) else { return false }
            ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        return drawn ? bytes.map(Int.init) : []
    }
}
