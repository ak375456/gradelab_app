import Foundation
import XCTest
@testable import GradeLab

final class KoreanIndonesianMalayLocalizationTests: XCTestCase {
    private let languages = ["ko", "id", "ms"]

    private func resources(for language: String, in bundle: Bundle = .main) throws -> Bundle {
        let url = try XCTUnwrap(bundle.url(forResource: language, withExtension: "lproj"))
        return try XCTUnwrap(Bundle(url: url))
    }

    func testCompiledEditorAndExportStrings() throws {
        for (language, project, curves, export) in [
            ("ko", "새 프로젝트", "곡선", "내보내기"),
            ("id", "Proyek Baru", "Kurva", "Ekspor"),
            ("ms", "Projek Baharu", "Lengkung", "Eksport")
        ] {
            let bundle = try resources(for: language)
            for (key, expected) in [("New Project", project), ("Curves", curves), ("Export", export)] {
                XCTAssertEqual(bundle.localizedString(forKey: key, value: nil, table: nil), expected)
            }
            let permission = bundle.localizedString(forKey: "NSPhotoLibraryAddUsageDescription", value: nil, table: "InfoPlist")
            XCTAssertTrue(permission.contains("GradeLab"), language)
        }
    }

    func testLocalizedPriceAndTimelineArgumentOrder() throws {
        for language in languages {
            let bundle = try resources(for: language)
            let discount = bundle.localizedString(forKey: "%lld%% off the %@ standard lifetime price. %@", value: nil, table: nil)
            let text = String(format: discount, arguments: [Int64(30), "$49.99", "Pro"])
            XCTAssertTrue(text.contains("30%") && text.contains("$49.99") && text.hasSuffix("Pro"), text)
            let time = bundle.localizedString(forKey: "%lld of %lld seconds, %@", value: nil, table: nil)
            let spoken = String(format: time, arguments: [Int64(4), Int64(29), "A"])
            XCTAssertTrue(spoken.hasPrefix(language == "ko" ? "총 29초 중 4초" : "4 "), spoken)
            XCTAssertTrue(spoken.hasSuffix("A"), spoken)
        }
    }

    #if !targetEnvironment(macCatalyst)
    func testShareExtensionBundlesEachLanguage() throws {
        let plugins = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let share = try XCTUnwrap(Bundle(url: plugins.appendingPathComponent("GradeLabShare.appex")))
        for language in languages {
            let bundle = try resources(for: language, in: share)
            let message = bundle.localizedString(forKey: "Ready to edit", value: "__missing__", table: nil)
            XCTAssertNotEqual(message, "__missing__", language)
        }
    }
    #endif
}
