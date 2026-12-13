import XCTest
import simd
@testable import GradeLab

final class ColorLayerTests: XCTestCase {
    func testLayerOrderOpacityAndVisibilityInMetal() throws {
        let context = try MetalContext()
        func sample(_ layers: [AdjustmentLayer]) throws -> SIMD3<Float> {
            let grade = GradeSettings(adjustmentLayers: layers)
            let data = try CubeExporter.data(grade: grade, size: 17, context: context)
            let cube = try CubeLUTParser().parse(String(decoding: data, as: UTF8.self))
            return cube.values[8 + 8 * 17 + 8 * 289]
        }
        var light = AdjustmentLayer(name: "Light", exposure: 1)
        let contrast = AdjustmentLayer(name: "Contrast", contrast: 75)
        let forward = try sample([light, contrast])
        XCTAssertGreaterThan(simd_distance(forward, try sample([contrast, light])), 0.05)
        let full = try sample([light])
        light.opacity = 50
        let half = try sample([light])
        XCTAssertGreaterThan(half.x, 0.5)
        XCTAssertLessThan(half.x, full.x)
        light.enabled = false
        XCTAssertEqual(try sample([light]).x, 0.5, accuracy: 0.0001)
        light.enabled = true
        light.opacity = 0
        XCTAssertEqual(try sample([light]).x, 0.5, accuracy: 0.0001)
    }

    func testFilmResolvesOnlyForRenderingAndCubeExcludesSpatialEffects() throws {
        let base = GradeSettings(contrast: 8, saturation: 22, advanced: AdvancedGrade(effects: FilmEffects(fade: 4)))
        for stock in FilmStock.allCases {
            var grade = base
            grade.filmPrint = stock.recipe
            let resolved = grade.resolvingFilm
            XCTAssertEqual(resolved.resolvingFilm, resolved)
            XCTAssertEqual(grade.contrast, 8)
            XCTAssertEqual(grade.advanced?.effects?.fade, 4)
            XCTAssertEqual(resolved.advanced?.effects?.fade, stock.recipe.fade + 4)
            XCTAssertTrue(FilmEffectsStage.isActive(GradeUniforms(settings: grade, bypass: false)))
            XCTAssertTrue(ProAccessPolicy.gradeRequirements(grade).contains(.filmEffects))
            let cube = grade.cubeGrade(includeLook: false)
            XCTAssertEqual(cube.advanced?.effects, FilmEffects(fade: stock.recipe.fade + 4))
            XCTAssertNil(ProAccessPolicy.gradeRequirement(cube))
            if stock == .mono { XCTAssertEqual(cube.saturation, -100) }
            let restored = try JSONDecoder().decode(GradeSettings.self, from: JSONEncoder().encode(grade))
            XCTAssertEqual(restored, grade)
            grade.filmPrint?.mix = 0
            XCTAssertEqual(grade.resolvingFilm, base)
        }
    }

    func testSceneCorrectionKeepsManualLayersAndReplacesPreviousCorrection() throws {
        let manual = AdjustmentLayer(name: "Manual", contrast: 20)
        let match = AdjustmentLayer.correction(ShotMatchAdjustment(exposure: 0.7, temperature: 18), strength: 75)
        let grade = GradeSettings(exposure: 0.2, adjustmentLayers: [manual, match])
        var updated = grade.withoutSceneMatch
        updated.layers.append(.correction(ShotMatchAdjustment(exposure: -0.5), strength: 80))
        XCTAssertEqual(updated.layers.count, 2)
        XCTAssertEqual(updated.layers.first, manual)
        XCTAssertEqual(updated.layers.last?.exposure, -0.5)
        XCTAssertEqual(updated.exposure, grade.exposure)
        XCTAssertEqual(try JSONDecoder().decode(GradeSettings.self, from: JSONEncoder().encode(updated)), updated)
    }

    @MainActor
    func testMultiClipEditsSkipLockedAndUndoTogether() throws {
        var project = VideoProject(sourceURL: URL(fileURLWithPath: "/tmp/layer-test.mov"),
                                   displayName: "Three clips", metadata: makeVideoMetadata(durationSeconds: 12))
        let first = try XCTUnwrap(project.timeline.firstVideoClip?.id)
        let second = try TimelineEditing.split(first, at: TimelineTime.seconds(4), in: &project)
        let third = try TimelineEditing.split(second, at: TimelineTime.seconds(8), in: &project)
        var locked = try XCTUnwrap(project.timeline.videoClip(id: third))
        locked.placement.isLocked = true
        project.timeline.tracks[0].items[2] = .video(locked)
        let model = try EditorViewModel(project: project)
        model.suspendPreviewForExport()
        var layer = AdjustmentLayer(name: "Shared", linked: true)
        for n in 1...8 {
            layer.saturation = Float(n)
            model.editLayers([first: [layer], second: [layer], third: [layer]], label: "Group", dragging: true)
        }
        model.flushGradeHistory()
        XCTAssertEqual(model.project.timeline.videoClip(id: first)?.gradeSettings.layers, [layer])
        XCTAssertEqual(model.project.timeline.videoClip(id: second)?.gradeSettings.layers, [layer])
        XCTAssertEqual(model.project.timeline.videoClip(id: third)?.gradeSettings.layers, [])
        model.undo()
        XCTAssertEqual(model.project.timeline, project.timeline)
        XCTAssertFalse(model.canUndo)
    }
}
