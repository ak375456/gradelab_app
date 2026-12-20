import XCTest
import UIKit
import UniformTypeIdentifiers
@testable import GradeLab

final class FileMediaImportTests: XCTestCase {
    private func temporaryDirectory() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    @MainActor
    private func waitForImport(_ coordinator: AppCoordinator) async throws {
        for _ in 0..<500 where coordinator.screen == .analyzing {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertNotEqual(coordinator.screen, .analyzing)
    }

    @MainActor
    func testSharedMovieOpensEditorAndPreservesPreviousEdits() async throws {
        let root = try temporaryDirectory()
        let store = ProjectStore(rootURL: root)
        let coordinator = AppCoordinator(projectStore: store, cameraRecordingStore: CameraRecordingStore(root: root),
                                         imageProjectStore: ImageProjectStore(rootURL: root))
        let sample = try XCTUnwrap(Bundle.main.url(forResource: "onboarding-1-before", withExtension: "mp4"))
        let movie = root.appendingPathComponent("Shared clip.MP4")
        try FileManager.default.copyItem(at: sample, to: movie)
        coordinator.requestedPanel = .cinemaDNA
        coordinator.handleOpenURL(movie)
        try await waitForImport(coordinator)
        XCTAssertEqual(coordinator.screen, .editor, coordinator.alert?.message ?? "")
        XCTAssertNil(coordinator.requestedPanel)
        let first = try XCTUnwrap(coordinator.editorModel)
        XCTAssertEqual(first.project.displayName, "Shared clip")
        XCTAssertNotEqual(first.project.sourceURL, movie)
        XCTAssertEqual(try Data(contentsOf: movie), try Data(contentsOf: first.project.sourceURL))
        let firstID = first.project.id
        _ = first.applyCoalescedGradeEdit(label: "Rename") {
            $0.displayName = "Just edited"
            return true
        }
        coordinator.persistEditorSettings(first.project, immediately: false)
        coordinator.handleOpenURL(sample)
        try await waitForImport(coordinator)
        XCTAssertEqual(coordinator.screen, .editor, coordinator.alert?.message ?? "")
        XCTAssertNotEqual(coordinator.editorModel?.project.id, firstID)
        let saved = try await store.loadProjects()
        XCTAssertEqual(saved.count, 2)
        XCTAssertEqual(saved.first { $0.id == firstID }?.displayName, "Just edited")
        coordinator.showHome()
        coordinator.importVideo(from: .file(movie))
        try await waitForImport(coordinator)
        XCTAssertEqual(coordinator.screen, .source)
    }

    @MainActor
    func testInvalidSharePreservesEditorAndBusyImport() async throws {
        let root = try temporaryDirectory()
        let coordinator = AppCoordinator(projectStore: ProjectStore(rootURL: root),
                                         cameraRecordingStore: CameraRecordingStore(root: root),
                                         imageProjectStore: ImageProjectStore(rootURL: root))
        let sample = try XCTUnwrap(Bundle.main.url(forResource: "onboarding-1-before", withExtension: "mp4"))
        let broken = root.appendingPathComponent("Broken.mov")
        try Data("invalid".utf8).write(to: broken)
        coordinator.handleOpenURL(try XCTUnwrap(URL(string: "https://example.com/movie.mp4")))
        XCTAssertEqual(coordinator.screen, .home)
        coordinator.handleOpenURL(sample)
        coordinator.handleOpenURL(broken)
        XCTAssertNotNil(coordinator.alert)
        coordinator.alert = nil
        try await waitForImport(coordinator)
        let editor = try XCTUnwrap(coordinator.editorModel)
        coordinator.handleOpenURL(broken)
        try await waitForImport(coordinator)
        XCTAssertNotNil(coordinator.alert)
        XCTAssertEqual(coordinator.screen, .editor)
        XCTAssertTrue(coordinator.editorModel === editor)
        XCTAssertEqual(coordinator.projects.count, 1)
        XCTAssertTrue(FileManager.default.fileExists(atPath: broken.path))
        coordinator.showHome()
    }

    @MainActor
    func testShareExtensionDeliveryIsImportedOnlyOnce() async throws {
        let root = try temporaryDirectory()
        let inbox = SharedVideoInbox(root: root.appendingPathComponent("SharedVideos"))
        let original = try XCTUnwrap(Bundle.main.url(forResource: "onboarding-1-before", withExtension: "mp4"))
        let partial = inbox.root.appendingPathComponent(".unfinished")
        try FileManager.default.createDirectory(at: partial, withIntermediateDirectories: true)
        try Data([1]).write(to: partial.appendingPathComponent("Partial.mov"))
        XCTAssertNil(try inbox.next())
        try inbox.stage(original, type: .mpeg4Movie, suggestedName: "Ocean.mp4")
        let delivery = try XCTUnwrap(inbox.next())
        XCTAssertEqual(delivery.movie.lastPathComponent, "Ocean.mp4")
        let coordinator = AppCoordinator(projectStore: ProjectStore(rootURL: root),
                                         cameraRecordingStore: CameraRecordingStore(root: root),
                                         imageProjectStore: ImageProjectStore(rootURL: root))
        coordinator.receiveSharedVideo(from: inbox)
        coordinator.receiveSharedVideo(from: inbox)
        try await waitForImport(coordinator)
        XCTAssertEqual(coordinator.screen, .editor, coordinator.alert?.message ?? "")
        let project = try XCTUnwrap(coordinator.editorModel?.project)
        XCTAssertEqual(project.displayName, "Ocean")
        XCTAssertEqual(try Data(contentsOf: project.sourceURL), try Data(contentsOf: original))
        XCTAssertNil(try inbox.next())
        XCTAssertFalse(FileManager.default.fileExists(atPath: delivery.movie.path))
        coordinator.receiveSharedVideo(from: inbox)
        XCTAssertEqual(coordinator.projects.count, 1)
        XCTAssertEqual(coordinator.screen, .editor)
        coordinator.showHome()
    }

    #if !targetEnvironment(macCatalyst)
    func testIOSIncludesShareExtension() throws {
        let plugins = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let share = try XCTUnwrap(Bundle(url: plugins.appendingPathComponent("GradeLabShare.appex")))
        let info = try XCTUnwrap(share.infoDictionary?["NSExtension"] as? [String: Any])
        XCTAssertEqual(info["NSExtensionPointIdentifier"] as? String, "com.apple.share-services")
        let attributes = try XCTUnwrap(info["NSExtensionAttributes"] as? [String: Any])
        let rule = try XCTUnwrap(attributes["NSExtensionActivationRule"] as? [String: Any])
        XCTAssertEqual(rule["NSExtensionActivationSupportsMovieWithMaxCount"] as? Int, 1)
        XCTAssertNotNil(SharedVideoInbox.shared)
    }

    func testIOSRegistersMovieEditor() throws {
        let types = try XCTUnwrap(Bundle.main.infoDictionary?["CFBundleDocumentTypes"] as? [[String: Any]])
        XCTAssertTrue(types.contains {
            $0["CFBundleTypeRole"] as? String == "Editor" &&
                ($0["LSItemContentTypes"] as? [String])?.contains("public.movie") == true
        })
    }
    #endif

    func testVideoFileCopyPreservesOriginalAndFilename() async throws {
        let root = try temporaryDirectory()
        let original = root.appendingPathComponent("Camera original.mov")
        // This service copies bytes; the shared metadata reader validates the movie afterward.
        let bytes = Data(repeating: 0x57, count: 1_048_579)
        try bytes.write(to: original)
        let service = VideoImportService(projectStore: ProjectStore(rootURL: root.appendingPathComponent("Projects")))
        let imported = try await service.importVideo(from: MediaImportSource.file(original))
        XCTAssertEqual(imported.displayName, "Camera original")
        XCTAssertEqual(imported.originalFilename, "Camera original.mov")
        XCTAssertNotEqual(imported.url, original)
        XCTAssertEqual(try Data(contentsOf: imported.url), bytes)
        XCTAssertEqual(try Data(contentsOf: original), bytes)
        try FileManager.default.removeItem(at: original)
        XCTAssertEqual(try Data(contentsOf: imported.url), bytes, "Projects must not depend on the external file")
    }

    func testVideoFileRejectsNonMovieWithoutChangingOriginal() async throws {
        let root = try temporaryDirectory()
        let source = root.appendingPathComponent("Notes.txt")
        try Data("Keep me".utf8).write(to: source)
        let service = VideoImportService(projectStore: ProjectStore(rootURL: root.appendingPathComponent("Projects")))
        do {
            _ = try await service.importVideo(from: source)
            XCTFail("Text must not be accepted as video")
        } catch {
            XCTAssertEqual(error as? VideoImportError, .unsupportedSelection)
        }
        XCTAssertEqual(try String(contentsOf: source, encoding: .utf8), "Keep me")
    }

    @MainActor
    func testPhotoFileUsesOriginalNameAndDurableCopy() async throws {
        let root = try temporaryDirectory()
        let source = root.appendingPathComponent("Studio photo.png")
        let image = UIGraphicsImageRenderer(size: CGSize(width: 24, height: 16)).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 24, height: 16))
        }
        try XCTUnwrap(image.pngData()).write(to: source)
        let imported = try await StillImageImportService.load(.file(source), store: ImageProjectStore(rootURL: root.appendingPathComponent("Projects")))
        XCTAssertEqual(imported.displayName, "Studio photo")
        XCTAssertEqual(imported.asset.metadata.fileName, "Studio photo.png")
        XCTAssertEqual(try Data(contentsOf: imported.asset.url), try Data(contentsOf: source))
        try FileManager.default.removeItem(at: source)
        XCTAssertNotNil(ImageDecoder.thumbnail(url: imported.asset.url))
    }
}
