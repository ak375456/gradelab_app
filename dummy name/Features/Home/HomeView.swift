import PhotosUI
import SwiftUI
import UIKit

struct HomeView: View {
    @ObservedObject var coordinator: AppCoordinator
    var openCamera: (() -> Void)?
    @State private var importPicker = false
    @State private var importingImage = false
    @State private var importFromFiles = AppPlatform.isMac
    @State private var settings = false
    @State private var showsFeedback = false
    @AppStorage(FeedbackReportStore.bannerDismissedKey) private var feedbackBannerDismissed = false
    @State private var checkedFeedbackBanner = false
    @State private var pendingDeletion: RecentProject?
    @State private var pendingCameraDeletion: CameraRecording?
    @ObservedObject private var store = ProStore.shared
    @State private var paywall = false

    /// The grade this screen is wearing, restored from the last time it was set.
    @State private var grade = HomeScreenGrade.restored()
    @State private var isGradingScreen = false
    /// Persisted, because the mark should invite a tap once in the life of the
    /// install rather than once per launch.
    @AppStorage("home.screenGrade.discovered") private var hasFoundScreenGrade = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.workspaceHeaderClearance) private var headerClearance

    @State private var wide = false
    @State private var showsLibrary = false
    @Environment(\.dynamicTypeSize) private var typeSize

    private var tool: HomeTool? {
        HomeTool.allCases.first { $0.panel == coordinator.requestedPanel }
    }

    var body: some View {
        VStack(spacing: 0) {
            if headerClearance.isActive {
                header
                    .padding(.horizontal, AppSpacing.standard)
                    .padding(.top, AppSpacing.compact)
                    .reservedRegionHeader()
            }
            ScrollView {
                VStack(alignment: .leading, spacing: AppSpacing.large) {
                    if !headerClearance.isActive { header }
                    if !showsLibrary {
                        if let tool {
                            toolLanding(tool)
                        } else {
                            if isGradingScreen {
                                ScreenGradePanel(grade: $grade, onClose: toggleScreenGrade)
                                    .transition(.scale(scale: 0.96, anchor: .top).combined(with: .opacity))
                            }
                            showcase(wide: wide && typeSize < .xxLarge)
                        }
                        pendingCaptures
                    }
                    recentProjects
                    if !showsLibrary && tool == nil && checkedFeedbackBanner && !feedbackBannerDismissed {
                        feedbackBanner
                    }
                }
                .padding(.horizontal, AppSpacing.standard)
                .padding(.top, headerClearance.isActive ? AppSpacing.standard : AppSpacing.compact)
                .padding(.bottom, AppSpacing.xLarge)
                .frame(maxWidth: 1000)
                .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            .id(showsLibrary ? "library" : (tool?.panel.rawValue ?? "home"))
        }
        .onGeometryChange(for: Bool.self) { $0.size.width >= 760 } action: { wide = $0 }
        .foregroundStyle(AppColors.textPrimary)
        .onChange(of: coordinator.requestedPanel) { _, _ in showsLibrary = false }
        .background {
            // SwiftUI lazily instantiates menu items. Keep key equivalents mounted.
            ZStack {
                Button { showImport(images: false) } label: { Color.clear }.workspaceShortcut(.importVideos)
                Button { showImport(images: true) } label: { Color.clear }.workspaceShortcut(.importPhoto)
            }
            .buttonStyle(.plain)
            .frame(width: 0, height: 0)
            .clipped()
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
        .background(grade.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .environment(\.homeScreenGrade, grade)
        // Lets the read-out on each grading slider be tapped for an exact value,
        // the way the same slider behaves in the editor.
        .numericEntryHost()
        .sheet(isPresented: $settings) { EditorSettings() }
        .sheet(isPresented: $showsFeedback) {
            NavigationStack {
                FeedbackView()
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Done") { showsFeedback = false }
                        }
                    }
            }
        }
        .sheet(isPresented: $paywall) { PaywallView() }
        .modifier(MediaImportPicker(isPresented: $importPicker, images: importingImage,
                                    allowsMultipleSelection: !importingImage, useFiles: importFromFiles,
                                    onSelection: { sources in
            if importingImage {
                if let source = sources.first { coordinator.importImage(from: source) }
            } else { coordinator.importVideos(from: sources) }
        }, onFailure: { error in
            coordinator.alert = .init(title: String(localized: "Couldn’t Import"), message: error.localizedDescription)
        }))
        // Catches the grade of someone who set it and then left without closing
        // the panel, which the close handler alone would lose.
        .onChange(of: scenePhase) { _, phase in
            if phase != .active { grade.persist() }
        }
        .task { await store.loadProducts() }
        .task {
            if !feedbackBannerDismissed, (try? await FeedbackService.localReceipt()) != nil {
                feedbackBannerDismissed = true
            }
            checkedFeedbackBanner = true
        }
    }

    private var feedbackBanner: some View {
        HStack(alignment: .top, spacing: 0) {
            Button { showsFeedback = true } label: {
                HStack(alignment: .top, spacing: AppSpacing.compact) {
                    Image(systemName: "bubble.left")
                        .font(AppTypography.headline)
                        .foregroundStyle(grade.accent)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: AppSpacing.xSmall) {
                        Text("Send anonymous feedback")
                            .font(AppTypography.bodyEmphasized)
                            .foregroundStyle(AppColors.textPrimary)
                        Text("Goes directly to the developer. No sign-in required.")
                            .font(AppTypography.caption)
                            .foregroundStyle(AppColors.textSecondary)
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
                .multilineTextAlignment(.leading)
                .padding(.leading, AppSpacing.standard)
                .padding(.vertical, AppSpacing.compact)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)

            Button { feedbackBannerDismissed = true } label: {
                Image(systemName: "xmark")
                    .font(AppTypography.sectionLabel)
                    .foregroundStyle(AppColors.textSecondary)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Dismiss feedback banner")
        }
        .appSurface()
    }

    /// Opening the panel is what counts as finding it: the invitation on the
    /// mark stops for good at that point, whether or not anything gets graded.
    private func toggleScreenGrade() {
        withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) {
            isGradingScreen.toggle()
        }

        if isGradingScreen {
            hasFoundScreenGrade = true
        } else {
            grade.persist()
        }
    }

    @ViewBuilder private var header: some View {
        if showsLibrary || tool != nil {
            Button {
                if showsLibrary { showsLibrary = false } else { coordinator.requestedPanel = nil }
            } label: {
                Label(showsLibrary ? (tool?.title ?? String(localized: "Home")) : String(localized: "Home"),
                      systemImage: "chevron.left")
                    .font(AppTypography.bodyEmphasized)
                    .frame(minHeight: 44)
            }
            .buttonStyle(.plain)
            .foregroundStyle(grade.accent)
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack(spacing: AppSpacing.small) {
                GradeLabMark(grade: grade, isOpen: isGradingScreen,
                             isInviting: !hasFoundScreenGrade, action: toggleScreenGrade)
                    .padding(.leading, -8)
                Text(verbatim: "GradeLab").font(.title.bold())
                    .lineLimit(1).minimumScaleFactor(0.72)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                if !store.hasPro && !store.isCheckingAccess {
                    Button { paywall = true } label: {
                        Text(verbatim: "PRO").font(.caption.weight(.semibold))
                            .padding(.horizontal, 10).padding(.vertical, 4)
                            .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(ProStyle.gold, lineWidth: 1))
                            .foregroundStyle(ProStyle.gold)
                            .frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                    }
                    .accessibilityLabel("Unlock GradeLab Pro")
                }
                Button { settings = true } label: {
                    Image(systemName: "gearshape").font(.title2).frame(width: 44, height: 44)
                }.accessibilityLabel("App settings").padding(.trailing, -8)
            }
            .dynamicTypeSize(...DynamicTypeSize.xxLarge)
            .buttonStyle(.plain)
        }
    }

    private func showImport(images: Bool, alternate: Bool = false) {
        importingImage = images
        importFromFiles = alternate ? !AppPlatform.isMac : AppPlatform.isMac
        importPicker = true
    }

    @ViewBuilder private func showcase(wide: Bool) -> some View {
        let tools = HomeTools { coordinator.requestedPanel = $0 }
        let comparison = HomeComparison(trySample: coordinator.trySampleClip)
        if wide {
            HStack(spacing: AppSpacing.large) {
                comparison.frame(minWidth: 0, maxWidth: .infinity)
                VStack(spacing: AppSpacing.large) {
                    actions
                    tools
                }.frame(minWidth: 0, maxWidth: .infinity)
            }
        } else {
            VStack(spacing: AppSpacing.standard) {
                comparison
                actions
            }
            tools
        }
    }

    @ViewBuilder private var actions: some View {
        if typeSize >= .xxLarge {
            VStack(spacing: AppSpacing.small) { newProject; camera }
        } else {
            HStack(spacing: AppSpacing.small) { newProject; camera }
        }
    }

    private var newProject: some View {
        Menu {
            imports
        } label: {
            Label("New Project", systemImage: "plus")
                .font(AppTypography.headline)
                .lineLimit(typeSize >= .xxLarge ? nil : 1)
                .minimumScaleFactor(0.85)
                .padding(.horizontal, AppSpacing.small)
                .frame(maxWidth: .infinity, minHeight: 52)
                .foregroundStyle(AppColors.editorBackground)
                .background(grade.accent, in: RoundedRectangle(cornerRadius: AppCornerRadius.control))
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private var camera: some View {
        if let openCamera {
            Button(action: openCamera) {
                Label("Camera", systemImage: "camera")
                    .font(AppTypography.headline)
                    .padding(.horizontal, AppSpacing.compact)
                    .frame(minWidth: 112, maxWidth: typeSize >= .xxLarge ? .infinity : 140, minHeight: 52)
                    .appSurface(cornerRadius: AppCornerRadius.control, fill: grade.surfaceRaised)
            }.buttonStyle(.plain)
        }
    }

    @ViewBuilder private var imports: some View {
        Button("Import Videos", systemImage: "film") { showImport(images: false) }
        Button("Import Photo", systemImage: "photo") { showImport(images: true) }
        Menu {
            Button("Import Videos", systemImage: "film") { showImport(images: false, alternate: true) }
            Button("Import Photo", systemImage: "photo") { showImport(images: true, alternate: true) }
        } label: {
            Label(AppPlatform.isMac ? "Import from Photos" : "Import from Files",
                  systemImage: AppPlatform.isMac ? "photo.on.rectangle" : "folder")
        }
    }

    private func toolLanding(_ tool: HomeTool) -> some View {
        VStack(alignment: .leading, spacing: AppSpacing.standard) {
            Label(tool.title, systemImage: tool.symbol).font(AppTypography.title)
                .foregroundStyle(grade.accent).accessibilityAddTraits(.isHeader)
            Text(tool.help).font(AppTypography.callout).foregroundStyle(AppColors.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            if tool == .cinema && !store.hasPro {
                Text("Preview for free. Export with Pro.").font(AppTypography.caption)
            }
            newProject
            Button(action: coordinator.trySampleClip) {
                Label("Try a sample clip", systemImage: "play.fill")
                    .frame(maxWidth: .infinity, minHeight: 44)
            }.buttonStyle(.plain).foregroundStyle(grade.accent)
        }
        .padding(AppSpacing.standard)
        .appSurface(fill: grade.surface)
    }

    @ViewBuilder private var pendingCaptures: some View {
        if !coordinator.pendingCameraRecordings.isEmpty {
            VStack(alignment: .leading, spacing: AppSpacing.compact) {
                Label("Recordings ready to open", systemImage: "camera.badge.ellipsis")
                    .font(AppTypography.headline)
                Text("Your originals are kept here until a project is saved.")
                    .font(AppTypography.caption).foregroundStyle(AppColors.textSecondary)
                ForEach(coordinator.pendingCameraRecordings) { recording in
                    PendingCameraRecordingRow(recording: recording,
                        originalURL: coordinator.cameraRecordingStore.mediaURL(for: recording),
                        isDeleting: coordinator.deletingCameraRecordings.contains(recording.id),
                        onOpen: { coordinator.openCameraRecording(recording) },
                        onDelete: { pendingCameraDeletion = recording })
                }
            }.padding(AppSpacing.standard).appSurface()
                .confirmationDialog("Delete recording?", isPresented: Binding(
                    get: { pendingCameraDeletion != nil }, set: { if !$0 { pendingCameraDeletion = nil } }),
                    titleVisibility: .visible, presenting: pendingCameraDeletion) { recording in
                        Button("Delete Recording", role: .destructive) {
                            Task { await coordinator.deleteCameraRecording(recording) }
                        }
                        Button("Cancel", role: .cancel) { pendingCameraDeletion = nil }
                    } message: { _ in
                        Text("This removes the recording from GradeLab and deletes its original video unless a saved project uses it. This cannot be undone.")
                    }
        }
    }

    /// Video and image documents in one list, newest first.
    ///
    /// They are separate documents with separate stores, but to the person
    /// looking at this screen they are simply the things they have worked on, so
    /// they are ordered together by when they were last touched.
    private enum RecentProject: Identifiable {
        case video(GradeProject)
        case image(ImageProject)

        var id: UUID {
            switch self {
            case .video(let project): project.id
            case .image(let project): project.id
            }
        }

        var updatedAt: Date {
            switch self {
            case .video(let project): project.updatedAt
            case .image(let project): project.updatedAt
            }
        }

        var thumbnail: String? {
            switch self {
            case .video(let project): project.thumbnailFileName
            case .image(let project): project.thumbnailFileName
            }
        }

        var duration: String? {
            guard case .video(let project) = self else { return nil }
            return TimecodeFormatter.string(from: project.timeline.duration.seconds)
        }

        var displayName: String {
            switch self {
            case .video(let project): project.displayName
            case .image(let project): project.displayName
            }
        }

        /// What deleting actually removes, said plainly. Both kinds keep the
        /// original in the photo library; what goes is the grade and the copy
        /// GradeLab made when it was imported.
        var deletionMessage: String {
            switch self {
            case .video:
                String(localized: "The grade and GradeLab’s imported copy of the footage are removed. The clip in your photo library is untouched.")
            case .image:
                String(localized: "The grade and GradeLab’s imported copy of the picture are removed. The photograph in your photo library is untouched.")
            }
        }
    }

    private var recents: [RecentProject] {
        (coordinator.projects.map(RecentProject.video)
            + coordinator.imageProjects.map(RecentProject.image))
            .sorted { $0.updatedAt > $1.updatedAt }
    }

    /// Either library failing to load is worth saying out loud here. The two
    /// fail independently, so a broken photo library still shows every video
    /// project that loaded — it only takes the empty state's place, never the
    /// rows'.
    private var libraryFailure: String? {
        coordinator.projectLoadFailure ?? coordinator.imageProjectLoadFailure
    }

    private var recentProjects: some View {
        VStack(alignment: .leading, spacing: AppSpacing.compact) {
            let entries = recents
            HStack {
                Text(showsLibrary ? "All Projects" : "Recent Projects")
                    .font(AppTypography.title).accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                if !showsLibrary && !entries.isEmpty {
                    Button { showsLibrary = true } label: {
                        HStack(spacing: 4) {
                            Text("View All")
                            Image(systemName: "chevron.right").font(AppTypography.caption)
                        }
                        .font(AppTypography.bodyEmphasized).foregroundStyle(grade.accent)
                        .frame(minHeight: 44).contentShape(Rectangle())
                    }.buttonStyle(.plain)
                }
            }

            if let libraryFailure {
                AppEmptyState(
                    title: "Projects couldn’t be loaded",
                    message: "\(libraryFailure)",
                    systemImage: "exclamationmark.triangle",
                    tint: grade.accent
                )
                .frame(maxWidth: .infinity)
                .appSurface(fill: grade.surface)
            }

            if !entries.isEmpty {
                if showsLibrary {
                    LazyVStack(spacing: AppSpacing.small) {
                        ForEach(entries) { entry in
                            HStack(spacing: 0) {
                                row(for: entry).contextMenu { deleteButton(entry) }
                                options(entry)
                            }
                        }
                    }
                } else {
                    let columns = Array(repeating: GridItem(.flexible(), spacing: AppSpacing.compact),
                                        count: typeSize.isAccessibilitySize ? 1 : (wide ? 4 : 2))
                    LazyVGrid(columns: columns, spacing: AppSpacing.compact) {
                        ForEach(entries.prefix(4)) { entry in
                            projectTile(entry)
                        }
                    }
                }
            } else if libraryFailure == nil {
                // Only when the library really is empty. Printing this over a
                // library that failed to read would tell the user their work
                // never existed.
                AppEmptyState(
                    title: "No projects yet",
                    message: "Your imported clips, photographs and non-destructive grades will appear here.",
                    systemImage: "rectangle.stack",
                    tint: grade.accent
                )
                .frame(maxWidth: .infinity)
                .appSurface(fill: grade.surface)
            }
        }
        // Confirmed rather than undoable: deleting frees the imported copy of
        // the media, and an undo that had to hold that copy back would not be
        // freeing the storage the user came here for.
        .confirmationDialog(
            Text("Delete “\(pendingDeletion?.displayName ?? "")”?"),
            isPresented: Binding(get: { pendingDeletion != nil },
                                 set: { if !$0 { pendingDeletion = nil } }),
            titleVisibility: .visible,
            presenting: pendingDeletion
        ) { entry in
            Button("Delete Project", role: .destructive) { delete(entry) }
            Button("Cancel", role: .cancel) { pendingDeletion = nil }
        } message: { entry in
            Text(entry.deletionMessage)
        }
    }

    private func deleteButton(_ entry: RecentProject) -> some View {
        Button("Delete Project", systemImage: "trash", role: .destructive) { pendingDeletion = entry }
    }

    private func options(_ entry: RecentProject) -> some View {
        Menu {
            Button("Open", systemImage: "folder") { open(entry) }
            deleteButton(entry)
        } label: {
            Image(systemName: "ellipsis").frame(width: 44, height: 44).contentShape(Rectangle())
        }.buttonStyle(.plain)
            .accessibilityLabel("Project options for \(entry.displayName)")
    }

    private func open(_ entry: RecentProject) {
        switch entry {
        case .video(let project): coordinator.openProject(project)
        case .image(let project): coordinator.openImageProject(project)
        }
    }

    private func projectTile(_ entry: RecentProject) -> some View {
        Button { open(entry) } label: {
            VStack(alignment: .leading, spacing: 0) {
                Color.clear.aspectRatio(1.65, contentMode: .fit)
                    .background(grade.surfaceRaised)
                    .overlay {
                        if let path = entry.thumbnail, let image = UIImage(contentsOfFile: path) {
                            Image(uiImage: image).resizable().scaledToFill()
                        } else {
                            Image(systemName: entry.duration == nil ? "photo" : "film")
                                .foregroundStyle(AppColors.textSecondary)
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: AppCornerRadius.control))
                    .allowsHitTesting(false)
                    .overlay(alignment: .bottomTrailing) {
                        Group {
                            if let duration = entry.duration { Text(duration).monospacedDigit() }
                            else { Image(systemName: "photo") }
                        }
                        .font(AppTypography.caption).foregroundStyle(.white)
                        .padding(.horizontal, 6).padding(.vertical, 3)
                        .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 6))
                        .padding(8)
                    }
                Text(entry.displayName).font(AppTypography.bodyEmphasized)
                    .lineLimit(1).truncationMode(.middle)
                    .padding(.trailing, 40).frame(minHeight: 44)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .contextMenu { deleteButton(entry) }
        .overlay(alignment: .bottomTrailing) { options(entry).padding(.trailing, -6) }
    }

    @ViewBuilder private func row(for entry: RecentProject) -> some View {
        switch entry {
        case .video(let project):
            Button { coordinator.openProject(project) } label: {
                ProjectRow(project: project)
            }
            .buttonStyle(.plain)
            .accessibilityHint(tool != nil ? "Opens the selected tool" : "Opens source information")
        case .image(let project):
            Button { coordinator.openImageProject(project) } label: {
                ImageProjectRow(project: project)
            }
            .buttonStyle(.plain)
            .accessibilityHint(tool != nil ? "Opens the selected tool" : "Opens the image grading workspace")
        }
    }

    private func delete(_ entry: RecentProject) {
        switch entry {
        case .video(let project): coordinator.deleteProject(project)
        case .image(let project): coordinator.deleteImageProject(project)
        }
        pendingDeletion = nil
    }
}

/// A video project's card.
///
/// Everything on it describes the PROJECT, never the clip it was started from.
/// The two agree only until the first edit: the card used to read its numbers
/// off the primary source, so a project built from two ten-second clips claimed
/// to be ten seconds long, and trimming, retiming or resizing the canvas left it
/// stating figures that were true of a file rather than of the movie.
private struct ProjectRow: View {
    let project: GradeProject
    @Environment(\.homeScreenGrade) private var grade

    /// The movie's length, which is where the last clip ends — not the source's.
    private var durationLabel: String {
        TimecodeFormatter.string(from: project.timeline.duration.seconds)
    }

    /// The canvas, which is what will be exported. A vertical canvas cut from
    /// landscape footage is the case this exists for.
    private var resolutionLabel: String { project.canvas.resolutionLabel }

    /// Nil when the document has no frame rate, and then nothing is shown. The
    /// canvas keeps `frameDuration` optional precisely so an unknown rate is
    /// never quietly printed as 30.
    private var frameRateLabel: String? { project.canvas.frameRateLabel }

    var body: some View {
        HStack(spacing: AppSpacing.compact) {
            thumbnail.frame(width: 92, height: 58)
                .clipShape(RoundedRectangle(cornerRadius: AppCornerRadius.small, style: .continuous))
            VStack(alignment: .leading, spacing: 5) {
                Text(project.displayName).font(AppTypography.bodyEmphasized).foregroundStyle(AppColors.textPrimary).lineLimit(1)
                HStack(spacing: 6) {
                    Text(project.canvas.resolutionClass ?? resolutionLabel)
                    if let frameRateLabel { Text("•"); Text(frameRateLabel) }
                    Text("•"); Text(durationLabel)
                }
                .font(AppTypography.caption).foregroundStyle(AppColors.textSecondary).lineLimit(1)
                Text(project.updatedAt.formatted(.relative(presentation: .named)))
                    .font(AppTypography.caption).foregroundStyle(AppColors.textTertiary)
            }
            Spacer(minLength: AppSpacing.small)
            Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold))
                .foregroundStyle(AppColors.textTertiary).accessibilityHidden(true)
        }
        .padding(AppSpacing.compact)
        .appSurface(fill: grade.surface)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(project.displayName), \(resolutionLabel), \(frameRateLabel ?? String(localized: "Unknown frame rate")), \(durationLabel)")
    }

    @ViewBuilder private var thumbnail: some View {
        if let path = project.thumbnailFileName, let image = UIImage(contentsOfFile: path) {
            Image(uiImage: image).resizable().scaledToFill()
        } else {
            ZStack { grade.surfaceRaised; Image(systemName: "film").foregroundStyle(AppColors.textTertiary) }
        }
    }
}


/// An image project's card.
///
/// It shows what a photograph has — dimensions, megapixels, format — and not
/// what it does not. There is no duration and no frame rate here, because a
/// still has neither and printing a placeholder for them would be a small lie
/// repeated on every row.
private struct ImageProjectRow: View {
    let project: ImageProject
    @Environment(\.homeScreenGrade) private var grade

    private var metadata: ImageMetadata { project.metadata }

    var body: some View {
        HStack(spacing: AppSpacing.compact) {
            thumbnail.frame(width: 92, height: 58)
                .clipShape(RoundedRectangle(cornerRadius: AppCornerRadius.small, style: .continuous))
            VStack(alignment: .leading, spacing: 5) {
                Text(project.displayName)
                    .font(AppTypography.bodyEmphasized)
                    .foregroundStyle(AppColors.textPrimary).lineLimit(1)
                HStack(spacing: 6) {
                    Text(metadata.resolutionLabel)
                    Text("•"); Text(metadata.megapixelLabel)
                    Text("•"); Text(metadata.formatLabel)
                }
                .font(AppTypography.caption).foregroundStyle(AppColors.textSecondary).lineLimit(1)
                Text(project.updatedAt.formatted(.relative(presentation: .named)))
                    .font(AppTypography.caption).foregroundStyle(AppColors.textTertiary)
            }
            Spacer(minLength: AppSpacing.small)
            Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold))
                .foregroundStyle(AppColors.textTertiary).accessibilityHidden(true)
        }
        .padding(AppSpacing.compact)
        .appSurface(fill: grade.surface)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(project.displayName), photograph, \(metadata.resolutionLabel), \(metadata.formatLabel)")
    }

    @ViewBuilder private var thumbnail: some View {
        if let path = project.thumbnailFileName, let image = UIImage(contentsOfFile: path) {
            Image(uiImage: image).resizable().scaledToFill()
        } else {
            ZStack { grade.surfaceRaised; Image(systemName: "photo").foregroundStyle(AppColors.textTertiary) }
        }
    }
}
