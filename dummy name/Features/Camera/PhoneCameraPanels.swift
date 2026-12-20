#if !targetEnvironment(macCatalyst)
import SwiftUI

enum PhoneGuideSection: String, CaseIterable {
    case grid = "Grid", frame = "Frame", guides = "Guides", exposure = "Exposure aid", peaking = "Focus peaking"
}

extension CameraWorkspace {
    @ViewBuilder func panelHeading(_ panel: PhoneCameraPanel) -> some View {
        switch panel {
        case .tool(.looks): lookSearchField
        case .tool(.assist):
            cameraChoices {
                ForEach(PhoneGuideSection.allCases, id: \.self) { section in
                    cameraChip(String(localized: String.LocalizationValue(section.rawValue)), selected: guideSection == section) {
                        guideSection = section
                    }
                }
            }
        case .tool(.exposure), .shutter:
            manualHeader(panel == .shutter ? "Shutter" : "Exposure",
                         toggle: Binding(get: { model.controls.manualExposure }, set: model.setManualExposure),
                         available: model.configuration?.limits.supportsExposure == true)
        case .tool(.focus):
            manualHeader("Focus", toggle: Binding(get: { model.controls.manualFocus }, set: model.setManualFocus),
                         available: model.configuration?.limits.supportsFocus == true)
        case .tool(.whiteBalance):
            Text("White balance").font(AppTypography.headline).lineLimit(1).minimumScaleFactor(0.6)
            Spacer(minLength: 0)
            if whiteBalanceManual { soundButton }
            Button {
                if !whiteBalanceManual && !model.controls.manualWhiteBalance { model.setManualWhiteBalance(true) }
                whiteBalanceManual.toggle()
            } label: {
                Text(whiteBalanceManual ? "Presets" : "Manual").font(AppTypography.secondary).foregroundStyle(AppColors.accent).frame(minHeight: 44)
            }.disabled(model.configuration?.limits.supportsWhiteBalance != true)
        case .lenses: Text("Choose camera lens").font(AppTypography.headline)
        case .audio: Text("Microphone").font(AppTypography.headline)
        case .heat: Label("Device is warm", systemImage: "thermometer.high").foregroundStyle(AppColors.warning)
        case .storage: Text("Recording time remaining").font(AppTypography.headline).lineLimit(1).minimumScaleFactor(0.7)
        default: EmptyView()
        }
    }

    private func manualHeader(_ title: LocalizedStringKey, toggle: Binding<Bool>, available: Bool) -> some View {
        HStack(spacing: 2) {
            Text(title).font(.system(size: 15, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.65)
            Spacer(minLength: 0)
            soundButton
            HStack(spacing: 0) {
                ForEach([false, true], id: \.self) { manual in
                    Button { if toggle.wrappedValue != manual { toggle.wrappedValue = manual } } label: {
                        Text(manual ? "Manual" : "Auto")
                            .font(.system(size: 13, weight: .medium)).lineLimit(1).minimumScaleFactor(0.65)
                            .frame(minWidth: 44, maxWidth: 64, minHeight: 32)
                            .background(manual == toggle.wrappedValue ? AppColors.surfacePressed : .clear, in: Capsule())
                            .frame(height: 44).contentShape(Rectangle())
                    }.accessibilityAddTraits(manual == toggle.wrappedValue ? .isSelected : [])
                }
            }.background(Capsule().fill(AppColors.surface).padding(.vertical, 4))
                .disabled(!available || !model.canZoom)
        }
    }

    private var soundButton: some View {
        Button { rulerSounds.toggle() } label: {
            Image(systemName: rulerSounds ? "speaker.wave.1" : "speaker.slash")
                .foregroundStyle(rulerSounds ? AppColors.accent : AppColors.textSecondary).frame(width: 44, height: 44)
        }.accessibilityLabel("Sound effects").accessibilityValue(rulerSounds ? String(localized: "On") : String(localized: "Off"))
    }

    @ViewBuilder func panelBody(_ panel: PhoneCameraPanel) -> some View {
        switch panel {
        case .tool(.looks): looksPanel
        case .tool(.exposure), .shutter: exposurePanel
        case .tool(.focus): focusPanel
        case .tool(.whiteBalance): phoneWhiteBalance
        case .tool(.assist): phoneGuides
        case .lenses:
            cameraChoices {
                ForEach(model.configuration?.lenses ?? []) { lens in
                    cameraChip(lens.name, selected: lens.id == model.configuration?.lensID,
                               icon: lens.isFront ? "person.crop.rectangle" : "camera") {
                        phonePanel = nil
                        if model.configuration?.lensID != lens.id { model.reconfigure(lensID: lens.id) }
                    }
                }
            }.disabled(!model.canConfigure)
        case .audio:
            CameraAudioMeter(levels: model.telemetry.audioDB, hasAudio: model.configuration?.hasAudio == true,
                             microphone: model.telemetry.microphone).panel
        case .heat:
            Text("Recording may stop if the device gets too warm. A lower frame rate or resolution can reduce the camera workload.")
                .font(AppTypography.caption).fixedSize(horizontal: false, vertical: true)
        case .storage:
            Text("Estimated from the selected resolution, frame rate and codec. During a take it updates from the recorded file size. Scene detail can change file sizes. Includes a 200 MB safety reserve.")
                .font(AppTypography.caption).fixedSize(horizontal: false, vertical: true)
        default: EmptyView()
        }
    }

    private var phoneWhiteBalance: some View {
        Group {
            if whiteBalanceManual {
                whiteBalancePanel
            } else {
                cameraChoices {
                    cameraChip(String(localized: "Auto"), selected: !model.controls.manualWhiteBalance) {
                        model.setManualWhiteBalance(false)
                    }
                    balancePreset("Daylight", icon: "sun.max", kelvin: 5500)
                    balancePreset("Cloudy", icon: "cloud", kelvin: 6500)
                    balancePreset("Tungsten", icon: "lightbulb", kelvin: 3200)
                }
            }
        }.disabled(!model.canZoom || model.configuration?.limits.supportsWhiteBalance != true)
    }

    private func balancePreset(_ name: String.LocalizationValue, icon: String, kelvin: Double) -> some View {
        let selected = model.controls.manualWhiteBalance && abs(model.controls.temperature - kelvin) < 1 && abs(model.controls.tint) < 1
        return cameraChip(String(localized: name), selected: selected, icon: icon) {
            model.controls.manualWhiteBalance = true
            model.controls.temperature = kelvin
            model.controls.tint = 0
            model.applyControls()
        }
    }

    var phoneFlickerOptions: some View {
        let fps = model.configuration?.selected.fps ?? 30
        let range = model.configuration?.limits.shutterRange(fps: fps) ?? (1.0 / 8000)...(1.0 / 30)
        return cameraChoices {
            ForEach(CameraFlicker.allCases) { option in
                cameraChip(option.title, selected: option == model.controls.flicker) { model.setFlicker(option) }
                    .disabled(option != .off && option.duration(fps: fps, range: range) == nil)
            }
        }.disabled(model.configuration?.limits.supportsExposure != true)
    }

    private var phoneGuides: some View {
        VStack(alignment: .leading, spacing: 10) {
            switch guideSection {
            case .grid:
                cameraChoices {
                    ForEach(CameraGrid.allCases) { grid in
                        cameraChip(grid.title, selected: grid == model.guides.grid) { model.guides.grid = grid }
                    }
                }
            case .frame:
                cameraChoices {
                    ForEach(CameraFrameGuide.allCases) { frame in
                        cameraChip(frame.title, selected: frame == model.guides.frame) { model.guides.frame = frame }
                    }
                }
            case .guides:
                compositionToggles
                Text("Guides help you compose. They never crop the recording. Exposure aids measure the displayed look.")
                    .font(.caption2).foregroundStyle(AppColors.textTertiary).fixedSize(horizontal: false, vertical: true)
            case .exposure: exposureAids
            case .peaking: CameraPeakingControls(assist: $model.assist)
            }
        }.font(AppTypography.callout)
    }
}

func cameraChoices<Content: View>(@ViewBuilder content: () -> Content) -> some View {
    ScrollView(.horizontal) {
        HStack(spacing: 4, content: content)
    }.scrollIndicators(.hidden).scrollBounceBehavior(.basedOnSize)
}

func cameraChip(_ label: String, selected: Bool, icon: String? = nil, action: @escaping () -> Void) -> some View {
    Button(action: action) {
        HStack(spacing: 4) {
            if let icon { Image(systemName: icon) }
            Text(label)
        }.font(.system(size: 13, weight: .medium))
            .foregroundStyle(selected ? AppColors.background : AppColors.textPrimary)
            .padding(.horizontal, 9).frame(minWidth: 44, minHeight: 34)
            .background(selected ? AppColors.accent : Color.clear, in: Capsule())
            .frame(minHeight: 44).contentShape(Rectangle())
    }.buttonStyle(.plain).accessibilityAddTraits(selected ? .isSelected : [])
}

struct PhoneCameraScope: View {
    @ObservedObject var model: CameraViewModel
    let close: () -> Void

    var body: some View {
        VStack(spacing: 2) {
            HStack(spacing: 4) {
                cameraChoices {
                    ForEach(ScopeType.allCases) { type in
                        cameraChip(type.title, selected: type == model.scopeSettings.type) { model.scopeSettings.type = type }
                    }
                }
                PhoneCameraDone(close: close)
            }.frame(height: 44)
            HStack(spacing: 10) {
                CameraScopesView(model: model, expanded: true, onToggle: close).trace(graticule: true)
                VStack(spacing: 0) {
                    Text(model.scopeColorSpace.axisLabel).font(.caption2)
                    Slider(value: $model.scopeSettings.intensity, in: ScopeSettings.intensityRange)
                        .accessibilityLabel("Scope intensity").tint(AppColors.accent)
                }.frame(width: 90)
            }.padding(.bottom, 3)
        }
    }
}
#endif
