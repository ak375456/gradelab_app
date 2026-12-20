import SwiftUI
import UIKit
import UniformTypeIdentifiers

final class ShareViewController: UIViewController {
    private let status = ShareStatus()
    private var transfer: Progress?

    override func viewDidLoad() {
        super.viewDidLoad()
        let host = UIHostingController(rootView: ShareView(status: status) { [weak self] in
            self?.finish()
        })
        addChild(host)
        host.view.frame = view.bounds
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(host.view)
        host.didMove(toParent: self)
        preferredContentSize = CGSize(width: 420, height: 310)

        let items = extensionContext?.inputItems as? [NSExtensionItem] ?? []
        let movies = items.flatMap { $0.attachments ?? [] }.filter {
            $0.hasItemConformingToTypeIdentifier(UTType.movie.identifier)
        }
        guard movies.count == 1, let provider = movies.first else {
            status.state = .failed(String(localized: "Select one video and share it again."))
            return
        }
        guard let inbox = SharedVideoInbox.shared else {
            status.state = .failed(String(localized: "Open GradeLab and import the video from New Project."))
            return
        }
        let type = provider.registeredContentTypes.first { $0.conforms(to: .movie) } ?? .movie
        let name = provider.suggestedName
        transfer = provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { [weak self] url, error in
            do {
                if let error { throw error }
                guard let url else { throw CocoaError(.fileReadUnknown) }
                try inbox.stage(url, type: type, suggestedName: name)
                Task { @MainActor in self?.status.state = .ready }
            } catch {
                Task { @MainActor in self?.status.state = .failed(error.localizedDescription) }
            }
        }
    }

    private func finish() {
        if case .ready = status.state {
            extensionContext?.completeRequest(returningItems: nil)
        } else {
            transfer?.cancel()
            extensionContext?.cancelRequest(withError: CocoaError(.userCancelled))
        }
    }
}

private final class ShareStatus: ObservableObject {
    enum State { case preparing, ready, failed(String) }
    @Published var state: State = .preparing
}

private struct ShareView: View {
    @ObservedObject var status: ShareStatus
    let finish: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: AppSpacing.standard) {
                switch status.state {
                case .preparing:
                    ProgressView().controlSize(.large).tint(AppColors.accent)
                    Text("Preparing video…").font(AppTypography.title)
                    AppButton("Cancel", kind: .quiet, action: finish)
                case .ready:
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(AppColors.accent)
                    Text("Ready to edit").font(AppTypography.title)
                    Text("Switch to GradeLab. Your video will open in the editor automatically.")
                        .font(AppTypography.body).foregroundStyle(AppColors.textSecondary)
                    AppButton("Done", expandsHorizontally: true, action: finish)
                case .failed(let message):
                    Image(systemName: "exclamationmark.triangle").foregroundStyle(AppColors.warning)
                    Text("Couldn’t share video").font(AppTypography.title)
                    Text(message).font(AppTypography.body).foregroundStyle(AppColors.textSecondary)
                    AppButton("Close", kind: .secondary, expandsHorizontally: true, action: finish)
                }
            }
            .font(.largeTitle)
            .foregroundStyle(AppColors.textPrimary)
            .multilineTextAlignment(.center)
            .frame(maxWidth: 380)
            .padding(AppSpacing.large)
            .frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center, for: .alignment)
        .background(AppColors.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
    }
}
