import SwiftUI

/// Lightweight transition browser: static symbols keep the panel responsive
/// while the actual preview remains the frame-accurate Metal compositor above.
struct TransitionPanel: View {
    @ObservedObject var model: EditorViewModel

    private let categories = ["BASIC", "MOVEMENT", "CAMERA", "WIPES", "GEOMETRIC", "CREATIVE", "STYLIZED", "ADVANCED"]

    /// Display only. These strings are matched against `TimelineTransitionType
    /// .category`, so the identity has to stay English.
    private static func categoryLabel(_ category: String) -> String {
        switch category {
        case "BASIC": String(localized: "BASIC")
        case "MOVEMENT": String(localized: "MOVEMENT")
        case "CAMERA": String(localized: "CAMERA")
        case "WIPES": String(localized: "WIPES")
        case "GEOMETRIC": String(localized: "GEOMETRIC")
        case "CREATIVE": String(localized: "CREATIVE")
        case "STYLIZED": String(localized: "STYLIZED")
        case "ADVANCED": String(localized: "ADVANCED")
        default: category
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("TRANSITIONS").font(.caption.weight(.bold)).foregroundStyle(AppColors.textSecondary)
                    if let transition = model.selectedTransition {
                        Text(transition.type.title).font(.headline)
                    } else if model.pendingTransitionCut != nil {
                        Text("Choose a transition for this cut").font(.caption).foregroundStyle(AppColors.textSecondary)
                    } else {
                        Text("Choose an effect at the playhead").font(.caption).foregroundStyle(AppColors.textSecondary)
                    }
                }
                Spacer()
                if model.selectedTransition != nil {
                    Button(role: .destructive, action: model.removeSelectedTransition) {
                        Label("Remove", systemImage: "trash")
                    }.buttonStyle(.removal).font(.caption.weight(.semibold))
                }
            }

            if let transition = model.selectedTransition {
                DurationSliderRow(value: transition.duration.seconds,
                                  range: model.selectedTransitionMinimumDuration...max(model.selectedTransitionMinimumDuration,
                                      model.selectedTransitionMaximumDuration),
                                  reset: min(model.selectedTransitionMaximumDuration,
                                             max(model.selectedTransitionMinimumDuration, TimelineTransitionEditing.defaultSeconds)),
                                  frameRate: model.durationDisplayFrameRate,
                                  snapPoints: DurationSliderRow.wholeSecondSnapPoints,
                                  change: model.setTransitionDuration,
                                  commit: { seconds in
                                      model.beginTransitionDurationEditing()
                                      model.setTransitionDuration(seconds)
                                      model.endTransitionDurationEditing()
                                  },
                                  onEditingChanged: { editing in
                                      if editing { model.beginTransitionDurationEditing() }
                                      else { model.endTransitionDurationEditing() }
                                  })
                .disabled(model.selectedTransitionDurationLimits == nil)
                .tint(AppColors.accent)
                .padding(10)
                .background(.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 10))
            }

            ScrollView(.vertical) {
                VStack(alignment: .leading, spacing: 14) {
                    transitionRow(title: nil, types: TimelineTransitionType.allCases.filter { $0.category == "BASIC" })
                    ForEach(categories.dropFirst(), id: \.self) { category in
                        transitionRow(title: Self.categoryLabel(category),
                                      types: TimelineTransitionType.allCases.filter { $0.category == category })
                    }
                }
            }.scrollIndicators(.visible)
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
    }

    @ViewBuilder
    private func transitionRow(title: String?, types: [TimelineTransitionType]) -> some View {
        if let title {
            Text(title).font(.caption2.weight(.bold)).foregroundStyle(AppColors.textSecondary)
        }
        ScrollView(.horizontal) {
            HStack(spacing: 9) {
                if title == nil {
                    transitionTile(title: String(localized: "None"), systemImage: "nosign",
                                   selected: model.selectedTransition == nil) {
                        model.removeSelectedTransition()
                    }
                }
                ForEach(types) { type in
                    transitionTile(title: type.title, systemImage: type.systemImage,
                                   selected: model.selectedTransition?.type == type) {
                        model.applyTransition(type)
                    }
                }
            }
        }.scrollIndicators(.hidden)
    }

    private func transitionTile(title: String, systemImage: String, selected: Bool,
                                action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: systemImage).font(.system(size: 19, weight: .medium))
                Text(title).font(.caption2.weight(.medium)).lineLimit(1)
            }
            .foregroundStyle(selected ? Color.black : Color.white)
            .frame(width: 82, height: 58)
            .background(selected ? AppColors.accent : Color.white.opacity(0.07),
                        in: RoundedRectangle(cornerRadius: 9))
            .overlay(RoundedRectangle(cornerRadius: 9)
                .stroke(selected ? AppColors.accent : Color.white.opacity(0.08), lineWidth: 1))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
