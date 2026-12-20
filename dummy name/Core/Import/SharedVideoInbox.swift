import Foundation
import UniformTypeIdentifiers

/// The provider's temporary URL is valid only inside its completion handler.
/// Publish a complete directory in one rename so a foreground scene never reads a partial movie.
struct SharedVideoInbox {
    static let groupID = "group.com.aftab.gradelab.share"
    let root: URL

    static var shared: SharedVideoInbox? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: groupID)
            .map { SharedVideoInbox(root: $0.appendingPathComponent("SharedVideos", isDirectory: true)) }
    }

    func stage(_ source: URL, type: UTType, suggestedName: String?) throws {
        let fm = FileManager.default
        let values = try source.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard type.conforms(to: .movie), values.isRegularFile == true, values.isSymbolicLink != true,
              let size = values.fileSize, size > 0 else { throw CocoaError(.fileReadCorruptFile) }
        let id = UUID().uuidString
        let staging = root.appendingPathComponent("." + id, isDirectory: true)
        try fm.createDirectory(at: staging, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: staging) }
        var folder = root
        var flags = URLResourceValues()
        flags.isExcludedFromBackup = true
        try folder.setResourceValues(flags)
        let ext = UTType(filenameExtension: source.pathExtension)?.conforms(to: .movie) == true
            ? source.pathExtension : type.preferredFilenameExtension ?? "mov"
        let proposed = (suggestedName ?? source.lastPathComponent) as NSString
        let base = (proposed.lastPathComponent as NSString).deletingPathExtension
        let name = base.isEmpty || base.hasPrefix(".") || base.contains("/") ? "Video" : base
        let file = staging.appendingPathComponent(name).appendingPathExtension(ext)
        try fm.copyItem(at: source, to: file)
        guard try file.resourceValues(forKeys: [.fileSizeKey]).fileSize == size else {
            throw CocoaError(.fileReadCorruptFile)
        }
        try fm.moveItem(at: staging, to: root.appendingPathComponent(id, isDirectory: true))
    }

    struct Delivery {
        let movie: URL
        fileprivate let folder: URL

        func discard() throws {
            try FileManager.default.removeItem(at: folder)
        }
    }

    func next() throws -> Delivery? {
        let fm = FileManager.default
        guard fm.fileExists(atPath: root.path) else { return nil }
        let folders = try fm.contentsOfDirectory(at: root, includingPropertiesForKeys: [.creationDateKey],
                                                options: .skipsHiddenFiles)
            .filter { UUID(uuidString: $0.lastPathComponent) != nil }
            .sorted { $0.created < $1.created }
        for folder in folders {
            let files = try fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil, options: .skipsHiddenFiles)
            if let movie = files.first(where: { UTType(filenameExtension: $0.pathExtension)?.conforms(to: .movie) == true }) {
                return Delivery(movie: movie, folder: folder)
            }
        }
        return nil
    }
}

private extension URL {
    var created: Date { (try? resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast }
}
