import SwiftUI
import UIKit

/// The still-image workspace: a picture, the Color tab, scopes, and export.
///
/// It is the same interface as the video editor with the parts a photograph does
/// not have taken out, not a different interface that resembles it. The panel
/// strip, the eight tools, the scope panel, the look strip, the preset grid and
/// the compare gesture are literally the same views — `GradingControls`,
/// `ScopePanel`, `GradeActionsMenu` — driven through `GradingModel`.
///
/// What is missing is missing on purpose: no transport, no timeline, no trim,
/// split, speed or audio, and no play button. There is nothing to play.
struct ImageEditorView: View {
    @ObservedObject var model: ImageEditorViewModel
    @ObservedObject private var gradeClipboard = GradeClipboard.shared
    let onBack: (ImageProject) -> Void
    let onSettingsChanged: (ImageProject, Bool) -> Void
    var panelRequest: Binding<GradePanel?> = .constant(nil)

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.workspaceHeaderClearance) private var headerClearance
    @State private var gradeScrollPosition = ScrollPosition(y: 0)
    @State private var help = false
    @State private var comparePinned = false
    @State private var savingPreset = false
    @State private var infoSheet = false
    @State private var settingsSheet = false
    @State private var confirmsResetAll = false
    @AppStorage("imageEditor.previewHeight") private var storedPreviewHeight: Double = 0
    @AppStorage("imageEditor.inspectorWidth") private var storedInspectorWidth: Double = 0
    @AppStorage("imageEditor.scopeHeight") private var storedScopeHeight: Double = 0
    @AppStorage(PhoneColorLayout.preferenceKey) private var phoneColorLayout = PhoneColorLayout.compact
    @State private var colorControlsExpanded = false
    private var usesCompactColorWorkspace: Bool {
        model.imageTool == .color && phoneColorLayout.isActiveOnThisDevice
            && !AdaptiveWorkspaceLayout.hasExpandedPhoneSpace(horizontal: horizontalSizeClass, vertical: verticalSizeClass)
    }
    @State private var holdingOriginal = false

    var body: some View {
        layout
            .background(AppColors.background.ignoresSafeArea())
            .foregroundStyle(AppColors.textPrimary)
            .preferredColorScheme(.dark)
            .buttonStyle(.plain)
            .numericEntryHost()
            .phoneColorLayoutIntroduction(
                isActive: usesCompactColorWorkspace && model.canGrade,
                canPresent: scenePhase == .active && !model.isPreparing && !model.showsExport
                    && !settingsSheet && !help && !savingPreset && !infoSheet
                    && !confirmsResetAll && model.editError == nil,
                settingsMenuTitle: String(localized: "Editor settings"),
                onOpenSettings: { settingsSheet = true })
            .onChange(of: panelRequest.wrappedValue != nil && !model.showsExport && !savingPreset
                      && !settingsSheet && !help && !infoSheet && !confirmsResetAll, initial: true) { _, requested in
                guard requested, let panel = panelRequest.wrappedValue else { return }
                panelRequest.wrappedValue = nil
                model.flushGradeHistory()
                model.imageTool = .color
                model.selectedPanel = panel
                gradeScrollPosition.scrollTo(edge: .top)
            }
            .onChange(of: holdingOriginal) { _, value in model.setOriginalVisible(value || comparePinned) }
            .onChange(of: comparePinned) { _, value in model.setOriginalVisible(value || holdingOriginal) }
            .onChange(of: model.project) { _, project in onSettingsChanged(project, false) }
            .onChange(of: phoneColorLayout) { _, _ in colorControlsExpanded = false }
            .onChange(of: model.imageTool) { _, _ in colorControlsExpanded = false }
            .onChange(of: model.selectedPanel) { _, _ in colorControlsExpanded = false }
            .onChange(of: verticalSizeClass) { _, value in
                if value == .compact { colorControlsExpanded = false }
            }
            .animation(.easeInOut(duration: 0.18), value: model.statusMessage)
            .onChange(of: scenePhase) { _, phase in
                model.handleScenePhase(active: phase == .active)
                if phase != .active {
                    comparePinned = false
                    model.setOriginalVisible(false)
                    onSettingsChanged(model.project, true)
                }
            }
            .onDisappear { model.setOriginalVisible(false) }
            .confirmationDialog("Reset all edits?", isPresented: $confirmsResetAll,
                                titleVisibility: .visible) {
                Button("Reset All Edits", role: .destructive) { model.resetAll() }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Every colour adjustment on this image goes back to neutral — look, curves, wheels, HSL and effects.")
            }
            .alert("Edit unavailable", isPresented: Binding(
                get: { model.editError != nil }, set: { if !$0 { model.editError = nil } })) {
                Button("OK", role: .cancel) { model.editError = nil }
            } message: { Text(model.editError ?? "") }
            .sheet(isPresented: $savingPreset) { SaveGradePresetSheet(model: model) }
            .sheet(isPresented: $model.showsExport) { ImageExportView(project: model.project) }
            .sheet(isPresented: $infoSheet) { ImageSourceInfoView(project: model.project) }
            .sheet(isPresented: $settingsSheet) { EditorSettings() }
            .sheet(isPresented: $help) {
                VStack(alignment: .leading, spacing: 24) {
                    Label(model.selectedPanel.title, systemImage: model.selectedPanel.symbol)
                        .font(.title2.weight(.semibold))
                    Text(model.selectedPanel.help).font(.body).foregroundStyle(AppColors.textSecondary)
                    Button("Got it") { help = false }.buttonStyle(.borderedProminent).tint(AppColors.accent)
                }
                .padding(28).presentationDetents([.medium])
                .presentationDragIndicator(.visible).preferredColorScheme(.dark)
            }
    }

    // MARK: - Layout

    private var layout: some View {
        GeometryReader { geometry in
            let size = AdaptiveWorkspaceLayout.budgetSize(geometry.size, headerHeight: headerClearance.height)
            VStack(spacing: 0) {
                header.reservedRegionHeader()
                if AdaptiveWorkspaceLayout.usesColumns(size: geometry.size, horizontalSizeClass: horizontalSizeClass,
                                                       idiom: UIDevice.current.userInterfaceIdiom, isMac: AppPlatform.isMac) {
                    HStack(spacing: 0) {
                        VStack(spacing: 0) {
                            preview
                            if scopesVisible {
                                if !usesCompactColorWorkspace {
                                    WorkspaceDivider(
                                        orientation: .horizontal, label: String(localized: "Resize the scopes"),
                                        onResize: { delta in
                                            setScopeHeight(scopeHeight(size, regular: true) - delta, in: size)
                                        },
                                        onBegin: beginWorkspaceResize, onEnd: endWorkspaceResize,
                                        onReset: { storedScopeHeight = 0 })
                                }
                                ScopePanel(model: model, isRegularWidth: true,
                                           traceHeight: usesCompactColorWorkspace ? ScopeLayout.compactTraceHeight : scopeHeight(size, regular: true),
                                           usesCompactLayout: usesCompactColorWorkspace)
                            }
                        }.frame(maxWidth: .infinity)
                        WorkspaceDivider(
                            orientation: .vertical, label: String(localized: "Resize the tools panel"),
                            onResize: { delta in
                                setInspectorWidth(inspectorWidth(size) - delta, in: size)
                            },
                            onBegin: beginWorkspaceResize, onEnd: endWorkspaceResize,
                            onReset: { storedInspectorWidth = 0 })
                        VStack(spacing: 0) { inspector; toolBar }
                            .frame(width: inspectorWidth(size))
                    }
                } else if usesCompactColorWorkspace {
                    PhoneColorWorkspace(
                        showsScopes: scopesVisible, isExpanded: colorControlsExpanded,
                        scopeHeight: ScopeLayout.compactHeight, transportHeight: 0, footerHeight: 44,
                        onResizeBegin: beginWorkspaceResize, onResizeEnd: endWorkspaceResize,
                        preview: { preview },
                        scope: { ScopePanel(model: model, isRegularWidth: false,
                                            traceHeight: ScopeLayout.compactTraceHeight, usesCompactLayout: true) },
                        transport: { EmptyView() }, controls: { inspector }, footer: { toolBar })
                } else {
                    preview.frame(height: previewHeight(size))
                    WorkspaceDivider(
                        orientation: .horizontal, label: String(localized: "Resize the preview"),
                        onResize: { delta in setPreviewHeight(previewHeight(size) + delta, in: size) },
                        onBegin: beginWorkspaceResize, onEnd: endWorkspaceResize,
                        onReset: { storedPreviewHeight = 0 })
                    if scopesVisible {
                        WorkspaceDivider(
                            orientation: .horizontal, label: String(localized: "Resize the scopes"),
                            onResize: { delta in
                                setScopeHeight(scopeHeight(size, regular: false) - delta, in: size)
                            },
                            onBegin: beginWorkspaceResize, onEnd: endWorkspaceResize,
                            onReset: { storedScopeHeight = 0 })
                        ScopePanel(model: model, isRegularWidth: false,
                                   traceHeight: scopeHeight(size, regular: false))
                    }
                    inspector
                    toolBar
                }
            }
        }
    }

    private var scopesVisible: Bool {
        model.scopeSettings.isEnabled && !model.isPreparing
            && !(usesCompactColorWorkspace && colorControlsExpanded)
    }
    /// True while the preview is being pinched, so the cutout tools can tell a
    /// zoom from a stroke.
    @State private var previewPinching = false
    private var backgroundInteractionActive: Bool {
        model.imageTool == .background &&
        (backgroundToolArmed || model.selectedBackgroundRemoval?.lasso?.isDrawn == true)
    }
    /// A cutout tool currently owns the one-finger drag over the picture.
    private var backgroundToolArmed: Bool {
        model.imageTool == .background &&
        (model.backgroundBrush != nil || model.isDrawingBackgroundLasso || model.isPickingBackgroundColor)
    }
    /// Tools keep their one-finger input while two fingers navigate.
    private var previewInteraction: PreviewInteraction {
        return backgroundToolArmed || model.isPickingCurveHue || model.isPickingWarpColor
            || model.selectedPanel == .mask ? .pinchOnly : .full
    }

    // MARK: - Header

    private var workspaceShortcuts: [WorkspaceShortcut] {
        [
            .init(.saveProject) {
                model.flushGradeHistory(); onSettingsChanged(model.project, true)
            },
            .init(.export, isEnabled: !model.isPreparing) { comparePinned = false; model.showsExport = true },
            .init(.undo, isEnabled: model.canUndo, run: model.undo),
            .init(.redo, isEnabled: model.canRedo, run: model.redo),
            .init(.compareOriginal, isEnabled: !model.isPreparing) { comparePinned.toggle() }
        ]
    }

    private var header: some View {
        HStack(spacing: 0) {
            Button { onBack(model.project) } label: {
                Image(systemName: "chevron.left").frame(width: 44, height: 44)
            }.accessibilityLabel("Back")
            Text(model.project.displayName).font(.caption.weight(.medium))
                .lineLimit(1).truncationMode(.middle)
                .frame(maxWidth: .infinity, alignment: .leading)
            Spacer(minLength: 0)
            if AppPlatform.supportsWorkspaceShortcuts {
                WorkspaceShortcutMenu(shortcuts: workspaceShortcuts,
                    isEnabled: !model.showsExport && !savingPreset && !infoSheet && !help && !settingsSheet
                        && !confirmsResetAll && model.editError == nil)
            }
            Button(action: model.undo) { Image(systemName: "arrow.uturn.backward").frame(width: 36, height: 44) }
                .disabled(!model.canUndo).accessibilityLabel("Undo")
            Button(action: model.redo) { Image(systemName: "arrow.uturn.forward").frame(width: 36, height: 44) }
                .disabled(!model.canRedo).accessibilityLabel("Redo")
            Menu {
                Button("Image information", systemImage: "info.circle") { infoSheet = true }
                if !AppPlatform.isMac && UIDevice.current.userInterfaceIdiom == .phone {
                    Button("Editor settings", systemImage: "gearshape") { settingsSheet = true }
                }
                // Confirmed, like every other action in the app that throws
                // work away. Disabled rather than confirmed-then-ignored when
                // the grade is already neutral, which is what `resetAll` does.
                Button("Reset all edits", systemImage: "arrow.counterclockwise", role: .destructive) {
                    confirmsResetAll = true
                }.disabled(!model.canGrade || model.settings == .neutral)
            } label: { Image(systemName: "ellipsis").frame(width: 44, height: 44) }
                .accessibilityLabel("Options")
            Button { comparePinned = false; model.showsExport = true } label: {
                Text("Export").font(.caption.weight(.semibold)).fixedSize()
                    .frame(width: 68, height: 30)
                    .background(AppColors.accent, in: RoundedRectangle(cornerRadius: 8))
                    .foregroundStyle(.black).frame(height: 44)
            }.fixedSize().disabled(model.isPreparing)
        }.padding(.trailing, 12)
    }

    // MARK: - Preview

    private var preview: some View {
        ZStack(alignment: .topLeading) {
            PreviewViewport(interaction: previewInteraction,
                            onPinchChanged: { previewPinching = $0 }) {
                ZStack {
                    MetalPreviewView(
                        renderer: model.renderer, settings: model.settings,
                        showsOriginal: model.showsOriginal, isPlaying: false,
                        redrawTime: 0, frameUpdateID: 0,
                        isActive: scenePhase == .active && !model.showsExport)
                    if model.selectedPanel == .mask && !model.showsOriginal {
                        GradeMaskOverlay(model: model, displayedRect: model.renderer.displayedVideoRect,
                                         isZooming: previewPinching)
                    }
                    if backgroundInteractionActive && !model.showsOriginal {
                        ImageBackgroundRemovalOverlay(model: model,
                                                      displayedRect: model.renderer.displayedVideoRect,
                                                      isZooming: previewPinching)
                    }
                    if model.isPickingCurveHue || model.isPickingWarpColor { colorPickingLayer }
                }
            } controls: {
                scopesButton
                PreviewCompareButton(isPinned: $comparePinned, showsOriginal: model.showsOriginal,
                                     onHoldChanged: { holdingOriginal = $0 })
                    .disabled(model.isPreparing)
            }
            if model.isPreparing {
                Color.black
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            if let status = model.statusMessage {
                VStack {
                    Spacer()
                    Text(status).font(.caption.weight(.medium))
                        .padding(.horizontal, 14).padding(.vertical, 8)
                        .background(.black.opacity(0.7), in: Capsule())
                        .foregroundStyle(AppColors.textPrimary)
                    Spacer()
                }
                .transition(.opacity).allowsHitTesting(false).accessibilityHidden(true)
            }
        }
        .background(.black).frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .accessibilityLabel("Image preview")
        .accessibilityAction(named: comparePinned ? "Show edited" : "Show original") { comparePinned.toggle() }
    }

    private var scopesButton: some View {
        Button {
            if usesCompactColorWorkspace && colorControlsExpanded {
                colorControlsExpanded = false
                model.setScopesEnabled(true)
            } else { model.setScopesEnabled(!model.scopeSettings.isEnabled) }
        } label: {
            PreviewToolbarLabel(title: "Scopes", symbol: "waveform",
                                isSelected: scopesVisible)
        }
        .accessibilityLabel(scopesVisible ? "Hide scopes" : "Show scopes")
        .accessibilityAddTraits(scopesVisible ? .isSelected : [])
    }

    private var colorPickingLayer: some View {
        GeometryReader { proxy in
            Color.white.opacity(0.001)
                .contentShape(Rectangle())
                .onTapGesture { location in
                    guard !previewPinching else { return }
                    let point = CGPoint(x: location.x / max(proxy.size.width, 1),
                                        y: location.y / max(proxy.size.height, 1))
                    let picked = model.isPickingWarpColor
                        ? model.pickWarpColor(atViewPoint: point)
                        : model.pickCurveHue(atViewPoint: point)
                    if picked { CurveHaptics.add() }
                }
                .overlay(alignment: .bottom) {
                    HStack(spacing: AppSpacing.small) {
                        Image(systemName: "eyedropper")
                        Text("Tap a colour in the picture")
                        Button("Cancel") {
                            model.isPickingCurveHue = false
                            model.isPickingWarpColor = false
                        }
                            .font(AppTypography.caption.weight(.semibold))
                            .foregroundStyle(AppColors.accent)
                    }
                    .font(AppTypography.caption)
                    .padding(.horizontal, AppSpacing.compact).padding(.vertical, AppSpacing.small)
                    .background(.black.opacity(0.7), in: Capsule())
                    .padding(.bottom, 44)
                }
        }
        .accessibilityLabel("Tap the picture to pick a colour")
    }

    // MARK: - Tools

    private var inspector: some View {
        Group {
            if model.imageTool == .background { ImageBackgroundRemovalPanel(model: model) }
            else {
                GradingControls(model: model, onSaveGrade: { savingPreset = true },
                                scrollPosition: $gradeScrollPosition,
                                usesCompactLayout: usesCompactColorWorkspace,
                                isExpanded: colorControlsExpanded,
                                onToggleExpanded: usesCompactColorWorkspace && verticalSizeClass != .compact
                                    ? { colorControlsExpanded.toggle() } : nil)
            }
        }
    }

    private var toolBar: some View {
        HStack(spacing: 8) {
            Button { model.imageTool = .color } label: {
                toolbarLabel("Color", systemImage: "camera.filters")
                    .foregroundStyle(model.imageTool == .color ? AppColors.accent : AppColors.textSecondary)
            }
            Button {
                model.imageTool = .background
                model.isPickingCurveHue = false
                model.isPickingWarpColor = false
            } label: {
                toolbarLabel("Remove BG", systemImage: "person.crop.rectangle")
                    .foregroundStyle(model.imageTool == .background ? AppColors.accent : AppColors.textSecondary)
            }
            Spacer()
            if model.imageTool == .color { Button { help = true } label: {
                Image(systemName: "questionmark.circle").frame(width: 44, height: 44)
            }.accessibilityLabel("How to use \(model.selectedPanel.title)") }
            if model.imageTool == .color { GradeActionsMenu(model: model, onSaveGrade: { savingPreset = true }) }

            if model.imageTool == .color {
                Button("Reset", action: model.resetPanel).font(.caption).frame(minWidth: 44, minHeight: 44)
            }
        }
        .frame(height: 44).padding(.horizontal, 12)
    }

    private func toolbarLabel(_ title: LocalizedStringKey, systemImage: String) -> some View {
        ViewThatFits(in: .horizontal) {
            Label(title, systemImage: systemImage).fixedSize(horizontal: true, vertical: false)
            Image(systemName: systemImage).frame(minWidth: 44)
        }
        .font(.caption.weight(.medium))
        .frame(minWidth: 44, minHeight: 44)
        .accessibilityLabel(Text(title))
    }

    // MARK: - Workspace sizing

    private func inspectorWidth(_ size: CGSize) -> CGFloat {
        let automatic = min(360, size.width * 0.46)
        return clampedInspectorWidth(storedInspectorWidth > 0 ? CGFloat(storedInspectorWidth) : automatic, in: size)
    }

    private func clampedInspectorWidth(_ value: CGFloat, in size: CGSize) -> CGFloat {
        let lower = min(260, size.width * 0.34)
        return min(max(value, lower), max(lower, min(620, size.width * 0.6)))
    }

    private func setInspectorWidth(_ value: CGFloat, in size: CGSize) {
        storedInspectorWidth = Double(clampedInspectorWidth(value, in: size))
    }

    private func previewHeight(_ size: CGSize) -> CGFloat {
        let automatic = size.height * (scopesVisible ? 0.34 : 0.48)
        return clampedPreviewHeight(storedPreviewHeight > 0 ? CGFloat(storedPreviewHeight) : automatic, in: size)
    }

    private func clampedPreviewHeight(_ value: CGFloat, in size: CGSize) -> CGFloat {
        let lower: CGFloat = 140
        return min(max(value, lower), max(lower, size.height * 0.72))
    }

    private func setPreviewHeight(_ value: CGFloat, in size: CGSize) {
        storedPreviewHeight = Double(clampedPreviewHeight(value, in: size))
    }

    private func scopeHeight(_ size: CGSize, regular: Bool) -> CGFloat {
        let automatic = ScopeLayout.automaticTraceHeight(isRegularWidth: regular)
        return clampedScopeHeight(storedScopeHeight > 0 ? CGFloat(storedScopeHeight) : automatic, in: size)
    }

    private func clampedScopeHeight(_ value: CGFloat, in size: CGSize) -> CGFloat {
        let lower: CGFloat = 90
        return min(max(value, lower), max(lower, size.height * 0.5))
    }

    private func setScopeHeight(_ value: CGFloat, in size: CGSize) {
        storedScopeHeight = Double(clampedScopeHeight(value, in: size))
    }

    /// A divider drag changes the drawable every frame; the renderer stands the
    /// spatial effects down for the length of it rather than reallocating.
    private func beginWorkspaceResize() { model.renderer.setInteractiveResize(true) }
    private func endWorkspaceResize() { model.renderer.setInteractiveResize(false) }
}
