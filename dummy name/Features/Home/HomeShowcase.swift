import SwiftUI

/// Share the paywall’s direction-aware wipe so vertical gestures scroll Home.
struct HomeComparison: View {
    let trySample: () -> Void
    @State private var split: CGFloat = 0.425
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: 4) {
            pictureView
            if typeSize.isAccessibilitySize { sampleButton }
        }
    }

    private var pictureView: some View {
        GeometryReader { proxy in
            let width = max(1, proxy.size.width)
            let height = proxy.size.height
            let x = split * width
            ZStack {
                coast
                coast.saturation(0.4).overlay(Color.gray.opacity(0.38))
                    .mask(alignment: .leading) { Rectangle().frame(width: x) }
                Rectangle().fill(.white).frame(width: 1.5).position(x: x, y: height / 2)
                HStack {
                    comparisonLabel("Before").opacity(split < 0.23 ? 0 : 1)
                    Spacer()
                    comparisonLabel("After").opacity(split > 0.77 ? 0 : 1)
                }
                .padding(AppSpacing.compact)
                .frame(maxHeight: .infinity, alignment: .top)
                Image(systemName: "chevron.left.chevron.right")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(.black)
                    .frame(width: 24, height: 24)
                    .background(.white, in: Circle())
                    .shadow(radius: 3, y: 1)
                    .frame(width: 48, height: 48).contentShape(Rectangle())
                    .position(x: x, y: height / 2)
            }
            .frame(width: width, height: height)
            .overlay {
                WipeGestures(onMove: { setSplit($0 / width) }, onDragging: { _ in })
            }
            .accessibilityElement()
            .accessibilityLabel("Before and after grading comparison")
            .accessibilityValue("\(Int(split * 100))% showing the ungraded image")
            .accessibilityAdjustableAction { direction in
                setSplit(split + (direction == .increment ? 0.1 : -0.1))
            }
        }
        .aspectRatio(1.6, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: AppCornerRadius.prominent, style: .continuous))
        .contentShape(Rectangle())
        .overlay(alignment: .bottom) {
            if !typeSize.isAccessibilitySize { sampleButton.padding(.bottom, 6) }
        }
    }

    private var coast: some View {
        Color.clear.overlay { Image("HomeCoast").resizable().scaledToFill() }
            .clipped().accessibilityHidden(true)
    }

    private func setSplit(_ value: CGFloat) { split = min(0.9, max(0.1, value)) }

    private func comparisonLabel(_ title: LocalizedStringKey) -> some View {
        Text(title).font(AppTypography.caption.weight(.medium)).foregroundStyle(.white)
            .padding(.horizontal, 10).padding(.vertical, 5)
            .background(.black.opacity(0.5), in: RoundedRectangle(cornerRadius: 8))
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            .accessibilityHidden(true)
    }

    private var sampleButton: some View {
        Button(action: trySample) {
            Label("Try a sample clip", systemImage: "play.fill")
                .font(.subheadline.weight(.medium)).foregroundStyle(.white)
                .padding(.horizontal, 14).padding(.vertical, 7)
                .background(.ultraThinMaterial, in: Capsule())
                .background(.black.opacity(0.5), in: Capsule())
                .frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint("Opens a new project with the sample video")
    }
}

enum HomeTool: CaseIterable {
    case cinema, film, auto

    var panel: GradePanel {
        switch self {
        case .cinema: .cinemaDNA
        case .film: .filmLab
        case .auto: .layers
        }
    }

    var title: String {
        self == .auto ? String(localized: "Auto Grade") : panel.title
    }

    var symbol: String {
        switch self {
        case .cinema: "rectangle.on.rectangle"
        case .film: "film"
        case .auto: "wand.and.stars"
        }
    }

    var image: String {
        switch self {
        case .cinema: "HomeCinema"
        case .film: "HomeFilm"
        case .auto: "HomeAuto"
        }
    }

    var help: String {
        switch self {
        case .cinema: String(localized: "Start with your video, photo, or a recent project. Then choose a reference photo to match its colors and contrast.")
        case .film: String(localized: "Choose a video, photo or recent project to try film stocks and adjust the finish.")
        case .auto: String(localized: "Choose a video, photo or recent project. Tap Auto Grade in Layers to add an editable correction.")
        }
    }
}

struct HomeTools: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let select: (GradePanel) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: AppSpacing.compact) {
            Text("Creative Tools").font(AppTypography.title).accessibilityAddTraits(.isHeader)
            let stacked = typeSize >= .xxLarge
            if stacked {
                VStack(spacing: 10) { tiles }
            } else {
                HStack(spacing: 10) { tiles }.frame(height: 136)
            }
        }
    }

    private var tiles: some View {
        ForEach(HomeTool.allCases, id: \.self) { tool in
            Button { select(tool.panel) } label: {
                VStack(alignment: .leading, spacing: 8) {
                    Image(systemName: tool.symbol).font(.headline)
                    Spacer(minLength: 12)
                    Text(tool.title).font(.subheadline.weight(.semibold))
                        .minimumScaleFactor(0.82)
                        .multilineTextAlignment(.leading)
                }
                .padding(10)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                .foregroundStyle(.white)
                .shadow(color: .black.opacity(0.65), radius: 3)
                .background {
                    Image(tool.image).resizable().scaledToFill()
                        .overlay(LinearGradient(colors: [.black.opacity(0.25), .clear, .black.opacity(0.8)],
                                                startPoint: .top, endPoint: .bottom))
                }
                .clipShape(RoundedRectangle(cornerRadius: AppCornerRadius.card, style: .continuous))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .frame(minWidth: 0, maxWidth: .infinity)
            .accessibilityLabel(tool.title)
        }
    }
}
