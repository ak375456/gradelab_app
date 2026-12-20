import SwiftUI
import XCTest
@testable import GradeLab

@MainActor
final class PhoneColorWorkspaceTests: XCTestCase {
    func testCompactPreferenceIsLimitedToIPhone() {
        XCTAssertTrue(PhoneColorLayout.usesCompact(.compact, idiom: .phone, isMac: false))
        XCTAssertFalse(PhoneColorLayout.usesCompact(.classic, idiom: .phone, isMac: false))
        for idiom in [UIUserInterfaceIdiom.pad, .mac, .unspecified] {
            XCTAssertFalse(PhoneColorLayout.usesCompact(.compact, idiom: idiom, isMac: false))
        }
        XCTAssertFalse(PhoneColorLayout.usesCompact(.compact, idiom: .phone, isMac: true))
    }

    func testClassicPreferenceSurvivesReopeningSettings() throws {
        let name = "GradeLab.PhoneColorLayoutTests.\(UUID())"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let first = AppStorage(wrappedValue: PhoneColorLayout.compact, PhoneColorLayout.preferenceKey, store: defaults)
        XCTAssertEqual(first.wrappedValue, .compact)
        first.wrappedValue = .classic
        let reopened = AppStorage(wrappedValue: PhoneColorLayout.compact, PhoneColorLayout.preferenceKey, store: defaults)
        XCTAssertEqual(reopened.wrappedValue, .classic)
        reopened.wrappedValue = .compact
        let compact = AppStorage(wrappedValue: PhoneColorLayout.classic, PhoneColorLayout.preferenceKey, store: defaults)
        XCTAssertEqual(compact.wrappedValue, .compact)
    }

    func testDefaultBudgetKeepsControlsAndNavigationVisibleWithScopes() {
        for height in [CGFloat(603), 671, 715, 804] {
            for transport in [CGFloat(0), 44] {
                for notice in [CGFloat(0), 36] {
                    let footer: CGFloat = 52 + notice
                    let preview = PhoneColorWorkspaceBudget.previewHeight(
                        height: height, scopeHeight: ScopeLayout.compactHeight,
                        transportHeight: transport, footerHeight: footer, isExpanded: false)
                    let controls = height - preview - ScopeLayout.compactHeight - transport - footer - WorkspaceDivider.thickness
                    XCTAssertGreaterThanOrEqual(controls, 200)
                    XCTAssertGreaterThanOrEqual(preview, 100)
                    XCTAssertLessThan(preview, height)
                }
            }
        }
        XCTAssertLessThan(ScopeLayout.compactHeight, 170, "the whole scope panel, including controls, must stay compact")
    }

    func testExpandingControlsReturnsScopeAndPreviewRoomToTheTool() {
        let height: CGFloat = 715
        let normal = PhoneColorWorkspaceBudget.previewHeight(
            height: height, scopeHeight: ScopeLayout.compactHeight, transportHeight: 44,
            footerHeight: 52, isExpanded: false)
        let expanded = PhoneColorWorkspaceBudget.previewHeight(
            height: height, scopeHeight: 0, transportHeight: 44, footerHeight: 52, isExpanded: true)
        XCTAssertLessThan(expanded, normal)
        XCTAssertGreaterThan(height - expanded - 44 - 52 - WorkspaceDivider.thickness, 400)
    }

    func testRememberedPreviewProportionsClampWhenScopesAndScreenSizeChange() {
        for height in [CGFloat(603), 715, 804] {
            for scope in [CGFloat(0), ScopeLayout.compactHeight] {
                for fraction in [0.01, 0.4, 0.7, 1.5, Double.nan] {
                    let available = PhoneColorWorkspaceBudget.movableHeight(
                        height: height, scopeHeight: scope, transportHeight: 44, footerHeight: 52)
                    let range = PhoneColorWorkspaceBudget.previewRange(available: available)
                    let preview = PhoneColorWorkspaceBudget.previewHeight(
                        height: height, scopeHeight: scope, transportHeight: 44, footerHeight: 52,
                        isExpanded: true, preferredFraction: fraction)
                    XCTAssertTrue(preview.isFinite)
                    XCTAssertTrue(range.contains(preview))
                    XCTAssertGreaterThanOrEqual(available - preview, PhoneColorWorkspaceBudget.minimumControls)
                }
            }
        }
        let enlarged = PhoneColorWorkspaceBudget.previewHeight(
            height: 715, scopeHeight: 0, transportHeight: 44, footerHeight: 52,
            isExpanded: true, preferredFraction: 0.6)
        XCTAssertGreaterThan(enlarged, 350, "an expanded single slider must let the user reclaim room for the viewer")
    }

    func testCompactSizingPreferencesStaySeparateFromEachOtherAndClassic() throws {
        let name = "GradeLab.PhoneColorSizingTests.\(UUID())"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        defaults.set(310.0, forKey: "editor.previewHeight")
        let normal = AppStorage(wrappedValue: 0.0, PhoneColorWorkspaceBudget.previewFractionKey, store: defaults)
        let expanded = AppStorage(wrappedValue: 0.0, PhoneColorWorkspaceBudget.expandedPreviewFractionKey, store: defaults)
        normal.wrappedValue = 0.55
        expanded.wrappedValue = 0.38
        let reopened = AppStorage(wrappedValue: 0.0, PhoneColorWorkspaceBudget.previewFractionKey, store: defaults)
        XCTAssertEqual(reopened.wrappedValue, 0.55)
        expanded.wrappedValue = 0 // double-tap reset only affects the active preset
        XCTAssertEqual(defaults.double(forKey: PhoneColorWorkspaceBudget.previewFractionKey), 0.55)
        XCTAssertEqual(defaults.double(forKey: PhoneColorWorkspaceBudget.expandedPreviewFractionKey), 0)
        XCTAssertEqual(defaults.double(forKey: "editor.previewHeight"), 310)
    }

    func testEveryAdjustmentHasADistinctAvailableSymbol() {
        let symbols = GradeParameter.allCases.map { $0.compactAppearance.symbol }
        XCTAssertEqual(Set(symbols).count, GradeParameter.allCases.count)
        for parameter in GradeParameter.allCases {
            XCTAssertNotNil(UIImage(systemName: parameter.compactAppearance.symbol), parameter.title)
        }
        for panel in GradePanel.allCases {
            XCTAssertNotNil(UIImage(systemName: panel.compactAppearance.symbol), panel.title)
        }
    }

    func testLayerFilmAndScenePanels() throws {
        let model = try makeModel()
        XCTAssertEqual(Array(model.availablePanels.suffix(7)), [.lut, .skin, .palette, .layers, .scene, .filmLab, .match])
        model.settings = GradeSettings(adjustmentLayers: [AdjustmentLayer(name: "Linked correction", linked: true)],
                                       filmPrint: FilmStock.tungsten.recipe)
        for width in [320, 660] {
            for tool in [GradePanel.layers, .scene, .filmLab] {
                model.selectedPanel = tool
                let content = ScrollView {
                    VStack {
                        switch tool {
                        case .layers: AdjustmentLayersPanel(model: model)
                        case .scene: SceneConsistencyPanel(model: model)
                        default: FilmLabPanel(model: model)
                        }
                    }.padding(.horizontal, 20)
                }
                try host(content.preferredColorScheme(.dark), size: CGSize(width: width, height: 710),
                         name: "lab-\(tool.rawValue)-\(width)") { view in
                    try self.assertNoHorizontalOverflow(view)
                }
            }
        }
    }

    func testSelectiveColorLayoutsAndUndo() throws {
        let model = try makeModel()
        let samples = PaletteColor.extract([0xff152337, 0xff3f7874, 0xff87adb0, 0xffd88650, 0xfff2d99f])
        for tool in [GradePanel.skin, .palette] {
            model.selectedPanel = tool
            for n in 1...10 {
                var grade = model.settings
                if tool == .skin { grade.skinProtection = SkinProtection(amount: Float(n * 8)) }
                else { grade.palette = samples; grade.palette?[0].hue = Float(n * 10) }
                model.setToolGrade(grade, panel: tool, dragging: true)
            }
            model.flushGradeHistory()
            for width in [320, 660] {
                let panel = ScrollView { SelectiveColorPanel(model: model).padding(.horizontal, 20) }
                try host(panel.preferredColorScheme(.dark), size: CGSize(width: width, height: 650),
                         name: "selective-\(tool.rawValue)-\(width)") { view in
                    try self.assertNoHorizontalOverflow(view)
                }
            }
        }
        model.undo()
        XCTAssertNil(model.settings.palette)
        XCTAssertEqual(model.settings.skinProtection?.amount, 80)
        model.undo()
        XCTAssertEqual(model.settings, .neutral)
        XCTAssertFalse(model.canUndo)
    }

    func testCinemaDNAWorkspaceAndUndo() throws {
        try render(size: CGSize(width: 320, height: 603), panel: .cinemaDNA, name: "dna-small")
        let model = try makeModel()
        model.selectedPanel = .cinemaDNA
        let samples = [0xff273344, 0xff34506c, 0xff78675a, 0xffd88650, 0xfff2d99f]
        var look = try XCTUnwrap(CinemaDNA.match(source: Array(repeating: 0xff666666, count: 5), reference: samples))
        model.setCinemaDNA(look, dragging: false)
        for width in [320.0, 660.0] {
            // Inspect the panel independently of the horizontally scrolling tool strip.
            let panel = ScrollView { CinemaDNAPanel(model: model, onSaveGrade: {}).padding(.horizontal, 20) }
            try host(panel.preferredColorScheme(.dark), size: CGSize(width: width, height: 740),
                     name: width == 320 ? "dna-compact" : "dna-wide") { view in
                try self.assertNoHorizontalOverflow(view)
            }
        }
        XCTAssertEqual(ProAccessPolicy.gradeRequirement(model.settings), .cinemaDNA)
        model.setCinemaDNA(nil, dragging: false)
        XCTAssertNil(ProAccessPolicy.gradeRequirement(model.settings))
        model.applyPreset(GradePreset(name: "Saved match", gradeSettings: GradeSettings(cinemaDNA: look)))
        XCTAssertEqual(model.settings.cinemaDNA, look)
        model.undo()
        XCTAssertNil(model.settings.cinemaDNA)
        model.undo()
        XCTAssertEqual(model.settings.cinemaDNA, look)
        for i in 0...10 {
            look.color = Float(i) / 10
            model.setCinemaDNA(look, dragging: true)
        }
        model.flushGradeHistory()
        model.undo()
        XCTAssertEqual(model.settings.cinemaDNA?.color, 0.8)
        model.undo()
        XCTAssertNil(model.settings.cinemaDNA)
        XCTAssertFalse(model.canUndo)
    }

    func testBalanceFitsCompactAndWideWorkspaces() throws {
        try render(size: CGSize(width: 320, height: 603), panel: .balance, name: "balance-small")
        try render(size: CGSize(width: 768, height: 960), panel: .balance, expanded: true, name: "balance-wide")
    }

    func testIPhone15ScopesAndExposureFitWithoutDisplacingTheFooter() throws {
        try render(size: CGSize(width: 393, height: 715), panel: .light, name: "iphone15-color-scopes")
    }

    func testSmallPhoneAndLargeTextRemainScrollable() throws {
        try render(size: CGSize(width: 320, height: 603), panel: .light,
                   textSize: .accessibility3, name: "small-phone-color-large-text")
    }

    func testExpandedCurvesKeepThePreviewAndNavigationOnScreen() throws {
        try render(size: CGSize(width: 393, height: 715), panel: .curves,
                   expanded: true, name: "iphone15-color-curves-expanded")
    }

    func testExpandedExposureCanGiveMoreRoomBackToTheViewer() throws {
        try render(size: CGSize(width: 393, height: 715), panel: .light,
                   expanded: true, preferredFraction: 0.6, name: "iphone15-color-resized-exposure")
    }

    func testTemperatureSelectorFitsSmallPhoneAndLargerText() throws {
        try render(size: CGSize(width: 320, height: 603), panel: .color,
                   textSize: .accessibility3, name: "small-phone-temperature-selector")
    }

    func testColorControlsAndScopesFitAFullWidthLandscapeInspector() throws {
        let model = try makeModel()
        let before = model.project
        let panel = GradingControls(model: model, usesCompactLayout: true)
        try host(panel, size: CGSize(width: 320, height: 280), name: "phone-landscape-color") { view in
            try self.assertNoHorizontalOverflow(view)
        }
        XCTAssertEqual(model.project, before)
    }

    func testActiveClarityFitsNarrowAndWideEffectsInspectors() throws {
        let model = try makeModel()
        model.selectedPanel = .effects
        model.gradeBinding(.effectClarity).wrappedValue = 60
        model.flushGradeHistory()

        for width in [320.0, 540.0] {
            let compact = width == 320
            let controls = ScrollView {
                FilmEffectsPanel(model: model).padding(.horizontal, 20)
            }
            try host(controls.environment(\.dynamicTypeSize, compact ? .accessibility3 : .large),
                     size: CGSize(width: width, height: 420),
                     name: compact ? "clarity-compact" : "clarity-wide") { view in
                try self.assertNoHorizontalOverflow(view)
            }
        }
        XCTAssertEqual(model.gradeBinding(.effectClarity).wrappedValue, 60)
        model.undo()
        XCTAssertEqual(model.gradeBinding(.effectClarity).wrappedValue, 0)
    }

    func testChangingTheLayoutPreservesTheGradeAndItsSingleUndoEntry() throws {
        let model = try makeModel()
        model.gradeBinding(.gradeExposure).wrappedValue = 0.7
        model.flushGradeHistory()
        let before = model.project
        let historyCount = model.history.undoEntries.count
        for compact in [true, false] {
            try host(GradingControls(model: model, usesCompactLayout: compact),
                     size: CGSize(width: 393, height: 320), name: compact ? "color-compact" : "color-classic") { view in
                if compact { try self.assertNoHorizontalOverflow(view) }
            }
        }
        XCTAssertEqual(model.project, before)
        XCTAssertEqual(model.history.undoEntries.count, historyCount)
        model.undo()
        XCTAssertEqual(model.gradeBinding(.gradeExposure).wrappedValue, 0, accuracy: 0.001)
    }

    func testPhotoUsesTheSameCompactControlsWithoutChangingItsEdits() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("phone-color-photo-\(UUID()).png")
        let image = UIGraphicsImageRenderer(size: CGSize(width: 48, height: 48)).image { context in
            UIColor.systemBlue.setFill(); context.fill(CGRect(x: 0, y: 0, width: 48, height: 48))
        }
        try XCTUnwrap(image.pngData()).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let project = ImageProject(displayName: "Color photo", asset: .init(id: UUID(), url: url,
                                                                          metadata: try ImageMetadataReader.read(url: url)))
        let model = try ImageEditorViewModel(project: project)
        XCTAssertEqual(Array(model.availablePanels.suffix(5)), [.lut, .skin, .palette, .layers, .filmLab])
        let panel = GradingControls(model: model, usesCompactLayout: true, onToggleExpanded: {})
        try host(panel, size: CGSize(width: 393, height: 300), name: "photo-compact-color") { view in
            try self.assertNoHorizontalOverflow(view)
        }
        XCTAssertEqual(model.project, project)
        XCTAssertFalse(model.canUndo)
    }

    func testLayoutSettingFitsPhoneWidth() throws {
        let view = NavigationStack {
            Form { PhoneColorLayoutSettings() }.navigationTitle("Settings")
        }.preferredColorScheme(.dark)
        try host(view, size: CGSize(width: 393, height: 350), name: "phone-color-layout-setting") { view in
            try self.assertNoHorizontalOverflow(view)
        }
    }

    func testExpandedScopeFitsWithTheSameFullSizeMenuControls() throws {
        let model = try makeModel()
        let savedScopes = model.scopeSettings
        model.setScopesEnabled(true)
        defer { savedScopes.save() }
        let panel = ScopePanel(model: model, isRegularWidth: false, traceHeight: 340,
                               usesCompactLayout: true, canExpand: false)
        try host(panel.preferredColorScheme(.dark), size: CGSize(width: 393, height: 404),
                 name: "phone-expanded-scope") { _ in }
        XCTAssertFalse(model.canUndo)
    }

    func testCubeExportSheetFitsPhoneAndTablet() throws {
        let model = try makeModel()
        for width in [320, 600] {
            try host(CubeExportSheet(snapshot: CubeExportSnapshot(model)),
                     size: CGSize(width: width, height: 520), name: "lut-\(width)") { view in
                try self.assertNoHorizontalOverflow(view)
            }
        }
    }

    private func eventCoordinator(root: URL) -> AppCoordinator {
        AppCoordinator(projectStore: ProjectStore(rootURL: root),
                       cameraRecordingStore: CameraRecordingStore(root: root),
                       imageProjectStore: ImageProjectStore(rootURL: root))
    }

    func testHomeLayouts() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = ProjectStore(rootURL: root)
        let sample = try XCTUnwrap(Bundle.main.url(forResource: "onboarding-1-before", withExtension: "mp4"))
        for name in ["HomeCoast", "HomeFilm"] {
            var project = VideoProject(sourceURL: sample, displayName: "A long project title — " + name,
                                       metadata: makeVideoMetadata(durationSeconds: 24))
            let url = try await store.thumbnailURL(for: project.id)
            try XCTUnwrap(UIImage(named: name)?.jpegData(compressionQuality: 0.8)).write(to: url)
            project.thumbnailFileName = url.path
            try await store.save(project)
        }
        let coordinator = eventCoordinator(root: root)
        // The synchronous rendering harness occupies the main actor, so let
        // the coordinator finish its asynchronous library load first.
        for _ in 0..<100 where coordinator.projects.isEmpty {
            try await Task.sleep(for: .milliseconds(20))
        }
        for name in ["HomeCoast", "HomeCinema", "HomeFilm", "HomeAuto"] {
            XCTAssertNotNil(UIImage(named: name))
        }
        for width in [320, 393, 844, 1024] {
            // Exercise both action layouts on Catalyst without requiring a camera.
            try host(HomeView(coordinator: coordinator, openCamera: width < 760 ? {} : nil),
                     size: CGSize(width: width, height: 850),
                     name: "home-\(width)") { try self.assertNoHorizontalOverflow($0) }
        }
        XCTAssertEqual(coordinator.projects.count, 2)
        try host(HomeView(coordinator: coordinator, openCamera: {}).dynamicTypeSize(.accessibility2),
                 size: CGSize(width: 320, height: 800), name: "home-large") {
            try self.assertNoHorizontalOverflow($0)
        }
    }

    func testSampleOpensEditableCopyAndAutoGradeUndoesInOneStep() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let coordinator = eventCoordinator(root: root)
        coordinator.trySampleClip()
        for _ in 0..<200 where coordinator.screen == .analyzing {
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertEqual(coordinator.screen, .editor, coordinator.alert?.message ?? "")
        XCTAssertEqual(coordinator.requestedPanel, .lut)
        let model = try XCTUnwrap(coordinator.editorModel)
        XCTAssertTrue(model.project.sourceURL.path.hasPrefix(root.path))
        XCTAssertEqual(coordinator.projects.count, 1)
        let original = model.project.timeline
        let result = await model.applyAutoGrade()
        XCTAssertNotNil(result)
        XCTAssertEqual(model.settings.layers.last?.id, result)
        XCTAssertEqual(model.settings.layers.last?.active, true)
        model.undo()
        XCTAssertEqual(model.project.timeline, original)
        XCTAssertFalse(model.canUndo)
        coordinator.showHome()
        XCTAssertNil(coordinator.requestedPanel)
    }

    func testCinemaDNAEventLandingAndURLValidation() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let coordinator = eventCoordinator(root: root)
        for route in ["https://cinema-dna", "gradelab://other", "gradelab://cinema-dna/file",
                      "gradelab://cinema-dna?project=123", "gradelab://cinema-dna#other"] {
            coordinator.handleEventURL(try XCTUnwrap(URL(string: route)))
            XCTAssertNil(coordinator.requestedPanel)
        }
        coordinator.handleEventURL(try XCTUnwrap(URL(string: "GradeLab://Cinema-DNA/")))
        XCTAssertEqual(coordinator.requestedPanel, .cinemaDNA)
        XCTAssertEqual(coordinator.screen, .home)
        for size in [CGSize(width: 320, height: 603), CGSize(width: 844, height: 390)] {
            try host(HomeView(coordinator: coordinator), size: size, name: "dna-link-\(Int(size.width))") { view in
                try self.assertNoHorizontalOverflow(view)
            }
        }
        #if !targetEnvironment(macCatalyst)
        let types = try XCTUnwrap(Bundle.main.infoDictionary?["CFBundleURLTypes"] as? [[String: Any]])
        XCTAssertTrue(types.contains { ($0["CFBundleURLSchemes"] as? [String])?.contains("gradelab") == true })
        #endif
    }

    func testCinemaDNAEventOpensVideoOnceWithoutChangingEdits() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let coordinator = eventCoordinator(root: root)
        let link = try XCTUnwrap(URL(string: "gradelab://cinema-dna"))
        let sample = try XCTUnwrap(Bundle.main.url(forResource: "onboarding-1-before", withExtension: "mp4"))
        let project = VideoProject(sourceURL: sample, displayName: "Cinema DNA",
                                   metadata: makeVideoMetadata(durationSeconds: 3))
        coordinator.openProject(project)
        XCTAssertEqual(coordinator.screen, .source)
        coordinator.handleEventURL(link)
        XCTAssertEqual(coordinator.screen, .editor)
        let model = try XCTUnwrap(coordinator.editorModel)
        let original = model.project
        let request = Binding(get: { coordinator.requestedPanel }, set: { coordinator.requestedPanel = $0 })
        let editor = EditorView(model: model, onBack: { _ in }, onShowSource: {}, onSettingsChanged: { _, _ in },
                                panelRequest: request)
        try host(editor, size: CGSize(width: 393, height: 800), name: "dna-link-video") { _ in
            XCTAssertEqual(model.selectedPanel, .cinemaDNA)
            XCTAssertNil(coordinator.requestedPanel)
            XCTAssertEqual(model.project, original)
            XCTAssertFalse(model.canUndo)
        }
        coordinator.showHome()
        coordinator.handleEventURL(link)
        coordinator.openProject(project)
        XCTAssertEqual(coordinator.screen, .editor)
        coordinator.showHome()
        XCTAssertNil(coordinator.requestedPanel)
        coordinator.openProject(project)
        XCTAssertEqual(coordinator.screen, .source)
    }

    func testCinemaDNAEventPreservesActivePhoto() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let url = root.appendingPathComponent("photo.png")
        let image = UIGraphicsImageRenderer(size: CGSize(width: 48, height: 48)).image { context in
            UIColor.systemBlue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 48, height: 48))
        }
        try XCTUnwrap(image.pngData()).write(to: url)
        let project = ImageProject(displayName: "Photo", asset: .init(id: UUID(), url: url,
                                                                     metadata: try ImageMetadataReader.read(url: url)))
        let coordinator = eventCoordinator(root: root)
        coordinator.openImageProject(project)
        let model = try XCTUnwrap(coordinator.imageEditorModel)
        let original = model.project
        coordinator.handleEventURL(try XCTUnwrap(URL(string: "gradelab://cinema-dna")))
        let request = Binding(get: { coordinator.requestedPanel }, set: { coordinator.requestedPanel = $0 })
        let editor = ImageEditorView(model: model, onBack: { _ in }, onSettingsChanged: { _, _ in },
                                     panelRequest: request)
        try host(editor, size: CGSize(width: 393, height: 800), name: "dna-link-photo") { _ in
            XCTAssertTrue(coordinator.imageEditorModel === model)
            XCTAssertEqual(model.selectedPanel, .cinemaDNA)
            XCTAssertNil(coordinator.requestedPanel)
            XCTAssertEqual(model.project, original)
            XCTAssertFalse(model.canUndo)
        }
    }

    private func makeModel() throws -> EditorViewModel {
        let project = VideoProject(sourceURL: URL(fileURLWithPath: "/tmp/phone-color-layout.mov"),
                                   displayName: "Color layout", metadata: makeVideoMetadata(durationSeconds: 10))
        let model = try EditorViewModel(project: project)
        model.suspendPreviewForExport()
        return model
    }

    private final class Measurements {
        var frames: [String: CGRect] = [:]
    }

    private func render(size: CGSize, panel: GradePanel, textSize: DynamicTypeSize = .large,
                        expanded: Bool = false, preferredFraction: Double = 0, name: String) throws {
        let model = try makeModel()
        model.selectedPanel = panel
        let savedScopes = model.scopeSettings
        model.setScopesEnabled(true)
        defer { savedScopes.save() }
        let before = model.project
        let measurements = Measurements()
        func measure<V: View>(_ view: V, _ name: String) -> some View {
            view.onGeometryChange(for: CGRect.self) { $0.frame(in: .named("phoneColor")) } action: {
                measurements.frames[name] = $0
            }
        }
        let root = PhoneColorWorkspace(
            showsScopes: !expanded, isExpanded: expanded, scopeHeight: ScopeLayout.compactHeight,
            transportHeight: 44, footerHeight: 52,
            preview: {
                measure(ZStack {
                    AppColors.surfaceRaised
                    VStack { Spacer(); Text("Preview").foregroundStyle(AppColors.textSecondary); Spacer()
                        HStack { Text("Fit"); Spacer(); Text("Compare") }.font(.caption)
                            .padding(.horizontal, 12).frame(height: 44).background(.black)
                    }
                }, "preview")
            },
            scope: {
                measure(ScopePanel(model: model, isRegularWidth: false, usesCompactLayout: true), "scope")
            },
            transport: {
                measure(HStack {
                    Image(systemName: "play.fill")
                    Spacer(); Text("00:00:00:00 / 00:00:10:00").font(.caption.monospacedDigit()); Spacer()
                }.padding(.horizontal, 16).frame(height: 44), "transport")
            },
            controls: {
                measure(GradingControls(model: model, usesCompactLayout: true,
                                        isExpanded: expanded, onToggleExpanded: {}), "controls")
            },
            footer: {
                measure(HStack {
                    Text("Timeline"); Spacer(); Text("Color").foregroundStyle(AppColors.accent)
                    Spacer(); Text("Mask"); Spacer(); Text("Speed")
                }.font(.caption).padding(.horizontal, 16).frame(height: 52), "footer")
            })
            .coordinateSpace(name: "phoneColor")
            .environment(\.dynamicTypeSize, textSize)
            .background(AppColors.background).foregroundStyle(AppColors.textPrimary)
            .preferredColorScheme(.dark).buttonStyle(.plain)
        try host(root, size: size, name: name, previewFraction: preferredFraction) { view in
            let footer = try XCTUnwrap(measurements.frames["footer"])
            let controls = try XCTUnwrap(measurements.frames["controls"])
            let preview = try XCTUnwrap(measurements.frames["preview"])
            XCTAssertLessThanOrEqual(footer.maxY, size.height + 1)
            XCTAssertGreaterThanOrEqual(footer.minY, controls.maxY - 1)
            XCTAssertGreaterThanOrEqual(controls.height, 200)
            XCTAssertGreaterThan(preview.height, 80)
            if preferredFraction == 0.6 {
                XCTAssertGreaterThan(preview.height, 350)
            }
            if !expanded {
                XCTAssertEqual(try XCTUnwrap(measurements.frames["scope"]).height,
                               ScopeLayout.compactHeight, accuracy: 1)
            }
            try self.assertNoHorizontalOverflow(view)
        }
        XCTAssertEqual(model.project, before, "rearranging controls must not change the grade or timeline")
        XCTAssertFalse(model.canUndo)
    }

    private func assertNoHorizontalOverflow(_ view: UIView) throws {
        func scrollViews(_ view: UIView) -> [UIScrollView] {
            (view as? UIScrollView).map { [$0] } ?? view.subviews.flatMap(scrollViews)
        }
        let scrolls = scrollViews(view)
        XCTAssertFalse(scrolls.isEmpty)
        // Curves and wheels contain intentional horizontal selectors inside
        // the vertical inspector. Check the inspector's viewport itself.
        for scroll in scrolls.prefix(1) {
            XCTAssertLessThanOrEqual(scroll.contentSize.width, scroll.bounds.width + 1)
        }
    }

    private func host<V: View>(_ root: V, size: CGSize, name: String,
                               previewFraction: Double = 0,
                               check: (UIView) throws -> Void) throws {
        let domain = "GradeLab.PhoneColorRenderTests.\(UUID())"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: domain))
        defer { defaults.removePersistentDomain(forName: domain) }
        defaults.set(previewFraction, forKey: PhoneColorWorkspaceBudget.previewFractionKey)
        defaults.set(previewFraction, forKey: PhoneColorWorkspaceBudget.expandedPreviewFractionKey)
        let controller = UIHostingController(rootView: root.defaultAppStorage(defaults)
            .frame(width: size.width, height: size.height).ignoresSafeArea())
        let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene
        let window = scene.map { UIWindow(windowScene: $0) } ?? UIWindow(frame: .zero)
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = controller; window.makeKeyAndVisible()
        defer { window.isHidden = true }
        controller.view.frame = window.bounds
        window.layoutIfNeeded()
        let end = Date().addingTimeInterval(0.3)
        while Date() < end { RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.02)) }
        controller.view.layoutIfNeeded()
        try check(controller.view)
        let image = UIGraphicsImageRenderer(size: size).image { controller.view.layer.render(in: $0.cgContext) }
        let attachment = XCTAttachment(image: image)
        attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
        let url = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("\(name).png")
        try XCTUnwrap(image.pngData()).write(to: url)
        print("PHONE_COLOR_SHOT \(url.path)")
    }
}
