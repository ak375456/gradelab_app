#if !targetEnvironment(macCatalyst)
import SwiftUI

enum PhoneCameraPanel: Hashable {
    case tool(CameraTool), shutter, zoom, lenses, format, audio, storage, heat, scope
}

/// Only the available safe area determines the picture. Opening a panel never changes its bounds.
struct PhoneCameraLayout {
    let preview: CGRect
    let header: CGRect
    let tools: CGRect
    let record: CGRect

    init(size: CGSize, largeText: Bool, clearance: WorkspaceHeaderClearance = .init()) {
        let w = size.width, h = size.height
        let side = w >= 520 && w > h * 1.2 && (clearance.leading == 0 && clearance.trailing == 0)
        let width = side ? min(410, max(300, (w * 0.43).rounded())) : w
        let bar = min(h, max(52, clearance.height))
        let bottom = min(86, max(0, (h - bar) * 0.42).rounded(.down))
        let available = h - bar - bottom
        let dock = side ? available : min(largeText ? 146 : 114, (available * 0.65).rounded(.down))
        header = CGRect(x: w - width, y: 0, width: width, height: bar)
        record = CGRect(x: w - width, y: h - bottom, width: width, height: bottom)
        tools = CGRect(x: w - width, y: record.minY - dock, width: width, height: dock)
        preview = side ? CGRect(x: 0, y: 0, width: w - width, height: h)
                       : CGRect(x: 0, y: bar, width: w, height: max(0, tools.minY - bar))
    }
}

private extension View {
    func cameraRegion(_ rect: CGRect) -> some View {
        frame(width: rect.width, height: rect.height).clipped().position(x: rect.midX, y: rect.midY)
    }
}

extension CameraWorkspace {
    func phoneWorkspace(size: CGSize) -> some View {
        let layout = PhoneCameraLayout(size: size, largeText: typeSize.isAccessibilitySize, clearance: clearance)
        return ZStack(alignment: .topLeading) {
            preview.cameraRegion(layout.preview)
            phoneHeader(width: layout.header.width).reservedRegionHeader().cameraRegion(layout.header)
            phoneTools.padding(.horizontal, 10).cameraRegion(layout.tools)
            phoneRecordBar.cameraRegion(layout.record)
        }
        .frame(width: size.width, height: size.height)
        .background(AppColors.background)
        .coordinateSpace(name: "phoneCamera")
        .simultaneousGesture(SpatialTapGesture(coordinateSpace: .named("phoneCamera")).onEnded { tap in
            if phonePanel == .zoom && !zoomFrame.isEmpty && !zoomFrame.contains(tap.location) { phonePanel = nil }
        })
        .onChange(of: phonePanel) { _, panel in
            if panel != .zoom { zoomFrame = .zero }
            if panel != .tool(.whiteBalance) { whiteBalanceManual = false }
            if panel != .tool(.assist) { guideSection = .grid }
        }
        .onChange(of: proControls) { _, _ in phonePanel = nil }
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    }

    private func phoneHeader(width: CGFloat) -> some View {
        HStack(spacing: 2) {
            Button(action: onClose) {
                Image(systemName: "xmark").font(.system(size: 17, weight: .medium)).frame(width: 44, height: 44)
            }.accessibilityLabel("Close camera").disabled(!model.canClose)
            if width < (model.telemetry.isHot ? 406 : 362) {
                Button { proControls.toggle() } label: {
                    Text(proControls ? String(localized: "Manual") : String(localized: "Simple"))
                        .font(.system(size: 12, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.65)
                        .frame(width: model.telemetry.isHot ? 50 : 66, height: 44).cameraGlass(radius: 22)
                }.accessibilityHint("Camera control mode")
            } else {
                CameraModePicker(pro: $proControls)
            }
            if model.telemetry.isHot {
                Button { phonePanel = .heat } label: {
                    Image(systemName: "thermometer.high").foregroundStyle(AppColors.warning).frame(width: 44, height: 44)
                }.accessibilityLabel("Device is warm. Show details")
            }
            Button { phonePanel = phonePanel == .format ? nil : .format } label: {
                let option = model.configuration?.selected
                let resolution = option?.isOpenGate == true ? "4:3" : option?.resolution ?? "1080p"
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 6) {
                        Text("\(resolution) · \(option?.fps ?? 30)").font(.system(size: 14, weight: .medium))
                            .monospacedDigit().fixedSize()
                        Image(systemName: "chevron.down").font(.system(size: 10, weight: .semibold))
                    }
                    VStack(spacing: 0) {
                        Text(resolution)
                        Text(String(option?.fps ?? 30))
                    }.font(.system(size: 12, weight: .medium)).monospacedDigit()
                }
                .padding(.horizontal, 8).frame(height: 36).cameraGlass(radius: 11)
                .frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
            }
            .accessibilityLabel("Recording format, \(model.configuration?.selected.title ?? String(localized: "Preparing"))")
            .accessibilityValue("\(model.configuration?.codec.title ?? "") · \(model.configuration?.selected.profile.badge ?? "")")
            .accessibilityHint("Opens resolution, frame rate, color profile and codec")
            .disabled(!model.canConfigure)
            resetButton
            interfaceToggle
        }.padding(.horizontal, 4).buttonStyle(.plain)
    }

    private var phoneRecordBar: some View {
        HStack(spacing: 10) {
            let meter = CameraAudioMeter(levels: model.telemetry.audioDB, hasAudio: model.configuration?.hasAudio == true,
                                         microphone: model.telemetry.microphone)
            Button {
                if model.configuration?.hasAudio == true { phonePanel = .audio }
                else if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            } label: {
                Group {
                    if model.configuration?.hasAudio == true {
                        meter.lanes(compact: true).frame(height: 24)
                    } else {
                        Label("No audio", systemImage: "mic.slash.fill").font(AppTypography.sectionLabel)
                            .lineLimit(2).minimumScaleFactor(0.7).foregroundStyle(AppColors.warning)
                    }
                }.frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
            }
            .disabled(model.configuration == nil)
            .accessibilityLabel(model.configuration?.hasAudio == true ? String(localized: "Microphone") : String(localized: "Microphone disabled. Video records without audio."))
            .accessibilityValue(meter.accessibilityReading)
            .accessibilityHint(model.configuration?.hasAudio == true ? String(localized: "Tap to see the full decibel scale") : String(localized: "Tap to enable microphone access in Settings"))
            recordButton
            Button { phonePanel = .storage } label: {
                VStack(alignment: .trailing, spacing: 4) {
                    if model.phase == .finishing { Text("Saving original…").font(.caption2) }
                    else if model.isRecording { recordingTime.font(.system(size: 14, weight: .semibold)) }
                    Text(model.recordingEstimate?.label ?? "—").font(.system(size: 14, weight: .medium, design: .monospaced))
                        .foregroundStyle(model.recordingEstimate?.isLow == true ? AppColors.warning : AppColors.textPrimary)
                    if !model.isRecording {
                        Text(ByteCountFormatter.string(fromByteCount: model.telemetry.freeBytes, countStyle: .file))
                            .font(.system(size: 12)).foregroundStyle(AppColors.textSecondary)
                    }
                }.lineLimit(1).minimumScaleFactor(0.7)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .trailing).contentShape(Rectangle())
            }.accessibilityHint("Show storage estimate details")
        }.buttonStyle(.plain).padding(.horizontal, 14)
    }

    @ViewBuilder private var phoneTools: some View {
        switch phonePanel {
        case .none, .zoom:
            VStack(spacing: 4) {
                if phonePanel == .zoom {
                    PhoneZoomBar(model: model, openLenses: { phonePanel = .lenses }, dismiss: { phonePanel = nil })
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("phoneCamera")) } action: { zoomFrame = $0 }
                } else if let notice = model.notice {
                    Text(notice).font(AppTypography.caption).lineLimit(2).minimumScaleFactor(0.75)
                        .frame(height: 52).accessibilityAddTraits(.updatesFrequently)
                } else { quickTools }
                if showsRecordingHint { recordingHint } else { phoneDashboard }
            }
        case .scope:
            PhoneCameraScope(model: model) { phonePanel = nil }
        case .format:
            PhoneCameraFormat(model: model) { phonePanel = nil }
        case .some(let panel):
            VStack(spacing: 4) {
                HStack(spacing: 4) {
                    panelHeading(panel)
                    Spacer(minLength: 0)
                    PhoneCameraDone { phonePanel = nil }
                }.frame(height: 44)
                ScrollView {
                    panelBody(panel).frame(maxWidth: .infinity).padding(.horizontal, 2)
                }
                .id(panel).id(guideSection).id(whiteBalanceManual)
                .scrollBounceBehavior(.basedOnSize)
                .scrollDismissesKeyboard(.interactively)
            }
            .tint(AppColors.accent).buttonStyle(.plain)
        }
    }

    private var quickTools: some View {
        HStack(spacing: 6) {
            quickButton(.looks, active: model.currentLook != nil || model.grade.saturation != 0 || model.grade.vibrance != 0)
                .disabled(!model.canConfigure)
            quickButton(.assist, active: model.guides.isEnabled || model.assist != ViewerAssistSettings())
            if model.scopeSettings.isEnabled {
                Button { phonePanel = .scope } label: {
                    CameraScopesView(model: model, expanded: false, onToggle: {}).trace(graticule: false)
                        .frame(maxWidth: .infinity).frame(height: 32).frame(height: 44).contentShape(Rectangle())
                }.accessibilityLabel("Expand \(model.scopeSettings.type.title)")
            }
            Button { phonePanel = .zoom } label: {
                Text(CameraGeometry.zoomLabel(model.displayedZoom))
                    .font(.system(size: 14, weight: .semibold)).monospacedDigit()
                    .foregroundStyle(AppColors.accent).padding(.horizontal, 8).frame(minWidth: 50, minHeight: 32)
                    .overlay(Capsule().strokeBorder(AppColors.accent))
                    .frame(minHeight: 44).contentShape(Rectangle())
            }
            .accessibilityLabel("Camera zoom. Current \(CameraGeometry.zoomLabel(model.displayedZoom))")
            .accessibilityHint("Pinch the picture for continuous zoom")
            .disabled(!model.canZoom)
        }.buttonStyle(.plain).frame(height: 52)
    }

    private func quickButton(_ item: CameraTool, active: Bool) -> some View {
        Button { phonePanel = .tool(item) } label: {
            HStack(spacing: 5) {
                Image(systemName: item.symbol).foregroundStyle(active ? AppColors.accent : AppColors.textSecondary)
                Text(item.title).lineLimit(1).minimumScaleFactor(0.68)
            }
            .font(.system(size: 14, weight: .medium))
            .frame(maxWidth: .infinity, minHeight: 44).contentShape(Rectangle())
        }
    }

    private var phoneDashboard: some View {
        HStack(spacing: 0) {
            let manual = model.controls.manualExposure
            let shutter = model.shutterUnit == .angle
                ? CameraGeometry.angleLabel(model.telemetry.shutter, fps: model.configuration?.selected.fps ?? 30)
                : CameraGeometry.shutterLabel(model.telemetry.shutter)
            if proControls {
                reading("ISO", "\(Int(model.telemetry.iso))", manual, .tool(.exposure))
                separator
                reading(model.shutterUnit == .angle ? "Angle" : "Shutter", shutter, manual, .shutter)
            } else {
                reading("Exposure", manual ? "\(Int(model.telemetry.iso)) · \(shutter)" : String(format: "%+.1f EV", model.controls.exposureBias),
                        manual, .tool(.exposure))
            }
            separator
            let locked = model.controls.manualWhiteBalance
            reading(proControls ? "WB" : "White balance", locked || proControls ? "\(Int(model.telemetry.temperature)) K" : String(localized: "Auto"),
                    locked, .tool(.whiteBalance))
            if proControls {
                separator
                reading("Focus", model.configuration?.limits.supportsFocus == false ? String(localized: "Fixed") :
                    String(format: "%.0f%%", model.telemetry.focus * 100), model.controls.manualFocus, .tool(.focus))
            }
        }.frame(height: 54).appSurface().buttonStyle(.plain).disabled(!model.canZoom)
    }

    private var separator: some View { Rectangle().fill(AppColors.border).frame(width: 1, height: 30) }

    private func reading(_ title: LocalizedStringKey, _ value: String, _ manual: Bool, _ panel: PhoneCameraPanel) -> some View {
        Button { phonePanel = panel } label: {
            VStack(spacing: 3) {
                Text(title).font(.system(size: typeSize.isAccessibilitySize ? 14 : 12)).foregroundStyle(AppColors.textSecondary)
                Text(value).font(.system(size: typeSize.isAccessibilitySize ? 17 : 15, weight: .semibold, design: .monospaced))
                    .foregroundStyle(manual ? AppColors.accent : AppColors.textPrimary)
            }.padding(.horizontal, 3).lineLimit(1).minimumScaleFactor(0.65)
                .frame(maxWidth: .infinity, minHeight: 50).contentShape(Rectangle())
        }.accessibilityValue(manual ? String(localized: "manual") : String(localized: "automatic"))
    }
}

struct PhoneCameraDone: View {
    let close: () -> Void
    var body: some View {
        Button(action: close) {
            Image(systemName: "checkmark").font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel("Done")
    }
}
#endif
