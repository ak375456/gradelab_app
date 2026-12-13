import XCTest
import UIKit
@testable import GradeLab

final class CinemaDNATests: XCTestCase {
    private let gray = [0xff202020, 0xff505050, 0xff808080, 0xffb0b0b0, 0xffe0e0e0]
    private let reference = [0xff102040, 0xff405060, 0xff808080, 0xffc0b090, 0xffffe0b0]

    func testPaletteAndIndependentControls() throws {
        var look = try XCTUnwrap(CinemaDNA.match(source: gray, reference: reference + [0xff000000, 0x000000ff]))
        XCTAssertEqual(look.palette, reference.map { $0 & 0xffffff })
        XCTAssertGreaterThan(look.shadows.z, look.shadows.x)
        XCTAssertGreaterThan(look.highlights.x, look.highlights.z)
        look.atmosphere = 0
        XCTAssertEqual(look.tint(look.shadows).x, look.tint(look.highlights).x)
        look.color = 0
        XCTAssertEqual(look.tint(look.shadows), .zero)
        XCTAssertNil(CinemaDNA.match(source: gray, reference: [0xff000000]))
    }

    func testIdentityAndPresetPersistence() throws {
        let identity = try XCTUnwrap(CinemaDNA.match(source: gray, reference: gray))
        XCTAssertEqual(identity.lift, .zero)
        XCTAssertEqual(identity.shadows, .zero)
        let dna = try XCTUnwrap(CinemaDNA.match(source: gray, reference: reference))
        let grade = GradeSettings(contrast: 18, cinemaDNA: dna)
        let saved = GradePreset(name: "Cinema", gradeSettings: grade)
        let restored = try JSONDecoder().decode(GradePreset.self, from: JSONEncoder().encode(saved))
        XCTAssertEqual(restored.gradeSettings, grade)
        XCTAssertEqual(GradeSettings(cinemaDNA: dna).stacked(onto: GradeSettings(contrast: 18)), grade)
        XCTAssertEqual(GradeUniforms(settings: grade, bypass: true).dnaAnchors, .zero)
        XCTAssertEqual(GradeUniforms(settings: grade, bypass: false).dnaAnchors.w, 1)
        XCTAssertNil(try JSONDecoder().decode(GradeSettings.self, from: JSONEncoder().encode(GradeSettings())).cinemaDNA)
    }

    @MainActor
    func testFreePhotoEditorCanPasteAndRemoveAMatchWithProRequiredAtExport() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("dna-\(UUID()).png")
        let image = UIGraphicsImageRenderer(size: CGSize(width: 48, height: 48)).image { context in
            UIColor(red: 0.28, green: 0.42, blue: 0.73, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 48, height: 48))
        }
        try XCTUnwrap(image.pngData()).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let grade = GradeSettings(contrast: 18, cinemaDNA: try XCTUnwrap(CinemaDNA.match(source: gray, reference: reference)))
        let project = ImageProject(displayName: "Saved match", asset: .init(
            id: UUID(), url: url, metadata: try ImageMetadataReader.read(url: url)), gradeSettings: grade)
        let model = try ImageEditorViewModel(project: project)
        XCTAssertTrue(model.canGrade, "\(model.colorSupport)")
        XCTAssertEqual(model.settings, grade)
        let clipboard = model.gradeClipboard
        let previous = clipboard.grade
        let name = clipboard.sourceName
        defer {
            if let previous { clipboard.copy(previous, from: name) } else { clipboard.clear() }
        }
        model.copyGrade()
        model.setCinemaDNA(nil, dragging: false)
        let remaining = GradeSettings(contrast: 18)
        XCTAssertEqual(model.settings, remaining)
        XCTAssertNil(ProAccessPolicy.gradeRequirement(model.settings))
        for mode in [GradePasteMode.replace, .addOnTop] {
            model.pasteGrade(mode)
            XCTAssertEqual(model.settings.cinemaDNA, grade.cinemaDNA)
            XCTAssertEqual(ProAccessPolicy.gradeRequirement(model.settings), .cinemaDNA)
            model.undo()
            XCTAssertEqual(model.settings, remaining)
        }
        model.undo()
        XCTAssertEqual(model.settings, grade)
        XCTAssertFalse(model.canUndo)
    }

    @MainActor
    func testMetalTransferAndSkinProtection() throws {
        let renderer = try LookPreviewRenderer(context: MetalContext(), colorSpace: ImageDecoder.workingColorSpace)
        let image = UIGraphicsImageRenderer(size: CGSize(width: 10, height: 10)).image { ctx in
            UIColor(red: 0.72, green: 0.49, blue: 0.36, alpha: 1).setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 10, height: 10))
        }
        let source = try XCTUnwrap(renderer.makeSourceTexture(from: image))
        func render(_ dna: CinemaDNA?) throws -> Data {
            let result = renderer.render(settings: GradeSettings(cinemaDNA: dna), source: source)
            return try XCTUnwrap(result?.cgImage?.dataProvider?.data) as Data
        }
        var dna = try XCTUnwrap(CinemaDNA.match(source: gray, reference: reference))
        dna.protectSkin = 0
        let before = try render(nil)
        XCTAssertNotEqual(try render(dna), before)
        dna.protectSkin = 1
        XCTAssertEqual(try render(dna), before)
    }
}
