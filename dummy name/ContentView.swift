import SwiftUI

struct ContentView: View {
    @StateObject private var coordinator = AppCoordinator()
    @Environment(\.scenePhase) private var scenePhase
    /// Shown once. Skipping and finishing set it alike — both mean the user is
    /// done with the flow.
    @AppStorage("onboarding.completed") private var onboardingCompleted = false

    var body: some View {
        ZStack {
            workspace.adaptivePhoneWorkspace()
            // A movie opened from another app goes straight to the workspace.
            if !onboardingCompleted && coordinator.screen == .home {
                // Above the workspace rather than in place of it, so the app
                // behind has already loaded its projects by the time the last
                // page is dismissed.
                OnboardingView {
                    withAnimation(.easeInOut(duration: 0.28)) { onboardingCompleted = true }
                }
                .transition(.opacity)
                .zIndex(1)
            }
        }
        #if !targetEnvironment(macCatalyst)
        .onOpenURL(perform: coordinator.handleOpenURL)
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { receiveSharedVideo() }
        }
        .onChange(of: coordinator.screen) { _, screen in
            if screen == .home && scenePhase == .active { receiveSharedVideo() }
        }
        #endif
    }

    private func receiveSharedVideo() {
        if let inbox = SharedVideoInbox.shared { coordinator.receiveSharedVideo(from: inbox) }
    }

    private var cameraAction: (() -> Void)? {
        #if targetEnvironment(macCatalyst)
        return nil
        #else
        guard !AppPlatform.isMac else { return nil }
        return { coordinator.showCamera() }
        #endif
    }

    private var workspace: some View {
        ZStack {
            switch coordinator.screen {
            case .home:
                HomeView(coordinator: coordinator, openCamera: cameraAction).transition(.opacity)
            #if !targetEnvironment(macCatalyst)
            case .camera:
                CameraView(onClose: coordinator.showHome, onRecording: coordinator.openCameraRecording)
                    .transition(.opacity)
            #endif
            case .analyzing:
                AnalyzingView(fileName: coordinator.analyzingFileName, media: coordinator.analyzingMedia)
                    .transition(.opacity)
            case .source:
                if let project = coordinator.activeProject {
                    SourceInfoView(
                        project: project,
                        onBack: coordinator.showHome,
                        onEdit: coordinator.openEditor,
                        onSetColorMode: coordinator.setColorMode
                    )
                    .transition(.opacity)
                }
            case .editor:
                if let model = coordinator.editorModel {
                    EditorView(
                        model: model,
                        onBack: coordinator.closeEditor,
                        onShowSource: { coordinator.closeEditor(project: model.project) },
                        onSettingsChanged: coordinator.persistEditorSettings,
                        panelRequest: $coordinator.requestedPanel
                    )
                    .transition(.opacity)
                }
            case .imageEditor:
                if let model = coordinator.imageEditorModel {
                    ImageEditorView(
                        model: model,
                        onBack: coordinator.closeImageEditor,
                        onSettingsChanged: coordinator.persistImageProject,
                        panelRequest: $coordinator.requestedPanel
                    )
                    .transition(.opacity)
                }
            }
        }
        .alert(item: $coordinator.alert) { alert in
            Alert(
                title: Text(alert.title),
                message: Text(alert.message),
                dismissButton: .default(Text("OK"))
            )
        }
    }
}
