@preconcurrency import AVFoundation
@preconcurrency import CoreVideo
import Foundation
@preconcurrency import Metal

final class VideoExporter: @unchecked Sendable {
    typealias StateHandler = @MainActor @Sendable (ExportState) -> Void

    /// Everything one frame needs from a grade: the uniform block, plus which
    /// creative look to bind. The identifier cannot live inside `GradeUniforms`,
    /// which is a fixed-layout block of floats shared with the shader.
    private struct FrameGrade {
        var uniforms: GradeUniforms
        let lookIdentifier: String?
        /// The curve control points, for the same reason: they resolve to a
        /// lookup texture, which cannot live inside the uniform block either.
        /// One block for the clip's own curves, then one per masked local grade.
        let curves: [AdvancedCurves?]
        /// The Color Warper, resolved the same way and for the same reason: the
        /// field is rebuilt from control points rather than carried as pixels.
        let warp: ColorWarp?
        /// The clip's masked local grades. Never carries a matte: Show Mask is
        /// an editor state and this type has no way to express one, so a matte
        /// cannot reach a file.
        let locals: LocalGradeStack

        init(settings: GradeSettings, masks: [MaskedGradeLayer] = [], bypass: Bool,
             aspect: Double = 1) {
            let program = GradeProgram(settings: settings, masks: masks,
                                       bypass: bypass, aspect: aspect)
            uniforms = program.uniforms
            lookIdentifier = program.lookIdentifier
            curves = program.curveRows
            warp = program.warp
            locals = program.locals
        }
    }

    private let context: MetalContext
    private let computePipeline: MTLComputePipelineState
    /// Noise reduction, shared with the preview. Built on first use for an
    /// export whose grade asks for it, and nil for every other export.
    private var noiseStage: NoiseReductionStage?
    /// The sliding window that keeps a few decoded frames either side of the
    /// one being written. Not a second decoder: the reader already walks the
    /// file in order, and this only changes when its frames are released.
    private var temporalWindow: TemporalExportWindow?
    /// What this device can hold. Applied here as well as in the preview, so
    /// the two agree about the window on the machine they are both running on.
    private var noiseCapability: NoiseReductionCapability?
    /// Relight, shared with the preview. Built for an export with a relit
    /// clip on the direct path and nil for every other export — a composited
    /// export is relit by the compositor, one layer at a time.
    private var relightStage: RelightStage?
    /// Each asset's depth identity and orientation, read once per export.
    private var relightSources: [UUID: RelightSourceInfo] = [:]
    /// Built lazily: 8-bit SDR exports never touch these.
    private let hdrPipeline: MTLComputePipelineState?
    private let sdr10Pipeline: MTLComputePipelineState?
    /// The colour mode of the export in flight. `render` branches on the source
    /// and destination formats, and an Apple Log frame is indistinguishable
    /// from a wide-SDR one by format alone — both are 10-bit 4:2:2 YCbCr — so
    /// the mode has to be carried rather than inferred.
    private var activeColorMode: ProjectColorMode = .sdr
    /// Apple Log to Rec.709, built on first use for an Apple Log export.
    /// Keyed by Log format: the same kernel, specialised for the input
    /// transform the source actually needs. Built on first use for that format,
    /// so an Apple Log export never compiles the Log 2 variant and vice versa.
    private var appleLogSDR10Pipelines: [String: MTLComputePipelineState] = [:]

    private func appleLogSDR10Pipeline(isLog2: Bool) -> MTLComputePipelineState? {
        let key = AppleLogSpecialization.key("gradeExportAppleLogSDR10", isLog2: isLog2)
        if let built = appleLogSDR10Pipelines[key] { return built }
        guard let state = AppleLogSpecialization.computePipeline(
            "gradeExportAppleLogSDR10", isLog2: isLog2,
            library: context.library, device: context.device) else { return nil }
        appleLogSDR10Pipelines[key] = state
        return state
    }
    private let stateLock = NSLock()
    private var activeSession: ExportSession?

    init(context: MetalContext) throws {
        self.context = context
        guard let function = context.library.makeFunction(name: "gradeExportBGRA") else {
            throw GradeLabError.rendererInitializationFailed
        }
        do {
            computePipeline = try context.device.makeComputePipelineState(function: function)
            hdrPipeline = try context.library.makeFunction(name: "gradeExportHDR").map {
                try context.device.makeComputePipelineState(function: $0)
            }
            sdr10Pipeline = try context.library.makeFunction(name: "gradeExportSDR10").map {
                try context.device.makeComputePipelineState(function: $0)
            }
        } catch {
            #if DEBUG
            print("Metal export pipeline failed: \(error)")
            #endif
            throw GradeLabError.rendererInitializationFailed
        }
    }

    func capabilities(
        for asset: VideoAsset,
        configuration: ExportConfiguration = .maximumQuality,
        project: VideoProject? = nil
    ) async -> ExportCapabilities {
        await ExportCapabilityChecker().check(asset: asset, configuration: configuration, project: project)
    }

    /// Streams decoded NV12 frames through Metal and returns the completed movie URL.
    /// State callbacks are delivered on the main actor for direct UI consumption.
    func export(
        asset: VideoAsset,
        settings: GradeSettings,
        configuration: ExportConfiguration = .maximumQuality,
        project: VideoProject? = nil,
        outputURL: URL? = nil,
        onStateChange: StateHandler? = nil
    ) async throws -> URL {
        let destinationURL = try makeDestinationURL(outputURL, configuration: configuration)
        let session = ExportSession(outputURL: destinationURL)
        try install(session)
        defer { removeActiveSession(ifMatching: session) }

        return try await withTaskCancellationHandler {
            do {
                await onStateChange?(.preparing)
                try session.checkCancellation()
                try ExportMediaSettings.validate(configuration)
                if let issue = ExportStorage.issue(at: destinationURL, estimatedBytes:
                    ExportStorage.estimatedBytes(asset: asset, configuration: configuration, project: project)) {
                    throw GradeLabError.exportFailed(issue)
                }
                relightSources = project.map(RelightSourceInfo.table(for:)) ?? [:]
                if let project {
                    let analysed = try await prepareRelightDepth(project: project, onStateChange: onStateChange)
                    if analysed { await onStateChange?(.preparing) }
                }
                try session.checkCancellation()
                let source: ExportSourceInfo
                if let project {
                    // Composite at the size being written, not at the canvas.
                    let target = configuration.dimensions(width: project.canvas.width,
                                                          height: project.canvas.height)
                    source = try await SequenceComposition.build(
                        project: project, context: self.context,
                        requestedRenderSize: CGSize(width: target.width, height: target.height)).source
                }
                else { source = try await ExportSourceInspector.inspect(asset) }
                try session.checkCancellation()

                let pipeline = try makeMediaPipeline(
                    source: source,
                    settings: settings,
                    configuration: configuration,
                    destinationURL: destinationURL
                )
                session.attach(reader: pipeline.reader, writer: pipeline.writer)
                try session.checkCancellation()

                activeColorMode = source.colorMode
                if source.colorMode.isAppleLog {
                    // Parsed once, off the frame loop: Apple's rendering LUT is
                    // 65 cubed.
                    context.luts.prepareRenderingLUT(named: AppleLogRendering.rec709LUTResourceName)
                }
                try start(pipeline, at: source.sessionStartTime)
                let initialProgress = ExportProgress.initial(
                    totalDuration: source.videoDurationSeconds,
                    presentationTime: source.videoTimeRange.start.seconds
                )
                await onStateChange?(.exporting(initialProgress))

                let finalProgress = try await encode(
                    pipeline: pipeline,
                    source: source,
                    settings: settings,
                    configuration: configuration,
                    session: session,
                    onStateChange: onStateChange
                )
                try session.checkCancellation()
                await onStateChange?(.finishing(finalProgress))

                var endTime = CMTimeRangeGetEnd(source.videoTimeRange)
                for audio in source.audioTracks {
                    let audioEnd = CMTimeRangeGetEnd(audio.timeRange)
                    if CMTimeCompare(audioEnd, endTime) > 0 { endTime = audioEnd }
                }
                // Closing the file and cancelling cannot overlap: a
                // `cancelWriting()` landing inside `finishWriting()` can leave
                // the completion handler uncalled, and this await would then
                // never resume. Taking the window first means a cancel arriving
                // during the close is recorded and acted on by the check below.
                guard session.beginFinishing() else { throw GradeLabError.exportCancelled }
                do {
                    defer { session.endFinishing() }
                    guard pipeline.writer.status == .writing else {
                        throw pipeline.writer.status == .cancelled
                            ? GradeLabError.exportCancelled
                            : writerFailure(pipeline.writer)
                    }
                    pipeline.writer.endSession(atSourceTime: endTime)
                    await pipeline.writer.finishWriting()
                }
                try session.checkCancellation()
                guard pipeline.writer.status == .completed else {
                    throw writerFailure(pipeline.writer)
                }

                context.flushTextureCache()

                // Open the file we just wrote and confirm it actually contains
                // what was asked for. An encoder can accept a configuration and
                // still produce something else; reporting the request as the
                // result would be reporting a guess as a measurement.
                let report = try await ExportOutputInspector.verify(
                    destinationURL, expecting: source.colorMode
                )
                #if DEBUG
                print("Export verified: \(report.summary)")
                #endif

                session.markCompleted()
                await onStateChange?(.completed(destinationURL))
                return destinationURL
            } catch {
                let resolvedError = resolve(error, session: session)
                session.cancelIO()
                context.flushTextureCache()
                await removeIncompleteOutput(at: destinationURL)

                switch resolvedError {
                case .exportCancelled:
                    await onStateChange?(.cancelled)
                default:
                    await onStateChange?(.failed(resolvedError.localizedDescription))
                }
                throw resolvedError
            }
        } onCancel: {
            session.requestCancellation()
        }
    }

    /// Cancels the currently active export. It is safe to call from UI code or a task
    /// cancellation handler; the in-flight export performs final file cleanup.
    func cancel() {
        stateLock.lock()
        let session = activeSession
        stateLock.unlock()
        session?.requestCancellation()
    }

    private func makeMediaPipeline(
        source: ExportSourceInfo,
        settings: GradeSettings,
        configuration: ExportConfiguration,
        destinationURL: URL
    ) throws -> MediaPipeline {
        let dimensions = configuration.dimensions(width: source.encodedWidth, height: source.encodedHeight)
        let fps = configuration.frameRate.value ?? source.nominalFrameRate
        // Same two helpers the checker uses. This site additionally never passed
        // `requiresMain10`, so a 10-bit source was probed for HEVC Main and
        // could start an export the encoder could not finish.
        let effectiveCodec = ExportMediaSettings.effectiveCodec(colorMode: source.colorMode, configuration: configuration)
        guard ExportCapabilityProbe.encoderIsSupported(
            width: dimensions.width,
            height: dimensions.height,
            expectedFrameRate: fps,
            videoBitRate: effectiveCodec.usesBitRate
                ? configuration.resolvedBitRate(width: dimensions.width, height: dimensions.height, fps: fps)
                : nil,
            codec: effectiveCodec,
            requiresMain10: ExportMediaSettings.requiresMain10(colorMode: source.colorMode, configuration: configuration)
        ) else {
            throw GradeLabError.unsupportedExport(
                String(localized: "This device cannot encode the selected configuration. Try another codec or lower dimensions.")
            )
        }

        let reader: AVAssetReader
        let writer: AVAssetWriter
        do {
            reader = try AVAssetReader(asset: source.asset)
            writer = try AVAssetWriter(outputURL: destinationURL, fileType: configuration.resolvedContainer.fileType)
        } catch {
            #if DEBUG
            print("Could not create export reader/writer: \(error)")
            #endif
            if ExportStorage.isOutOfSpace(error) { throw GradeLabError.insufficientStorage }
            throw GradeLabError.exportFailed(String(localized: "The export session could not be prepared."))
        }
        writer.shouldOptimizeForNetworkUse = configuration.optimizeForNetworkUse

        let videoOutput: AVAssetReaderOutput
        if let composition = source.videoComposition {
            let output = AVAssetReaderVideoCompositionOutput(videoTracks: source.compositionVideoTracks ?? [source.videoTrack], videoSettings: ExportMediaSettings.videoReaderSettings(colorMode: source.colorMode))
            // Schedule only the requested output frames. Sampling a 60 fps
            // composition at 30 fps afterwards renders and discards half of
            // the fully graded/layered frames.
            if let fps = configuration.frameRate.value,
               let scheduled = composition.mutableCopy() as? AVMutableVideoComposition {
                scheduled.frameDuration = CMTime(value: 1, timescale: CMTimeScale(fps))
                output.videoComposition = scheduled
            } else {
                output.videoComposition = composition
            }
            videoOutput = output
        } else {
            videoOutput = AVAssetReaderTrackOutput(track: source.videoTrack, outputSettings: ExportMediaSettings.videoReaderSettings(colorMode: source.colorMode))
        }
        // Normally false: the reader's own memory is handed straight to Metal
        // and released before the next frame is asked for, which is the whole
        // reason an export can run at 4K without a copy per frame.
        //
        // Temporal noise reduction changes that. It holds a few frames back so
        // it can see either side of the one being written, and those buffers
        // come out of the decoder's pool. If the pool is smaller than the
        // window, holding the window would starve it and the read would never
        // return. So when the window is in use the frames are copied out of the
        // decoder's memory — a cost paid only by the exports that need it.
        videoOutput.alwaysCopiesSampleData = Self.needsTemporalFrames(
            settings: settings, source: source)
        guard reader.canAdd(videoOutput) else {
            throw GradeLabError.unsupportedExport(
                String(localized: "The source video cannot be decoded as \(ExportMediaSettings.readerFormatDescription(colorMode: source.colorMode)) on this device.")
            )
        }
        reader.add(videoOutput)

        let videoSettings = ExportMediaSettings.videoWriterSettings(
            source: source,
            configuration: configuration
        )
        guard writer.canApply(outputSettings: videoSettings, forMediaType: .video) else {
            throw GradeLabError.unsupportedExport(
                String(localized: "This device cannot apply the requested video export settings.")
            )
        }
        let videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: videoSettings)
        videoInput.expectsMediaDataInRealTime = false
        let sx = CGFloat(dimensions.width) / CGFloat(source.encodedWidth)
        let sy = CGFloat(dimensions.height) / CGFloat(source.encodedHeight)
        var transform = source.preferredTransform
        // Scale the presentation translation along its transformed output axes.
        transform.tx *= abs(transform.a) > abs(transform.c) ? sx : sy
        transform.ty *= abs(transform.b) > abs(transform.d) ? sx : sy
        videoInput.transform = transform
        if source.naturalTimeScale > 0 {
            videoInput.mediaTimeScale = source.naturalTimeScale
        }
        guard writer.canAdd(videoInput) else {
            throw GradeLabError.unsupportedExport(
                String(localized: "This device cannot encode a video track at the requested dimensions.")
            )
        }
        writer.add(videoInput)

        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: videoInput,
            sourcePixelBufferAttributes: ExportMediaSettings.writerPixelBufferAttributes(
                source: source,
                configuration: configuration
            )
        )

        var audioPipelines: [AudioPipeline] = []
        audioPipelines.reserveCapacity(source.audioTracks.count)
        let audioSources = source.gradesBaked ? Array(source.audioTracks.prefix(1)) : source.audioTracks
        for (index, originalAudioSource) in audioSources.enumerated() {
            // A composited timeline is mixed to one stereo track; otherwise each
            // source track is preserved as its own.
            let audioSource: ExportAudioTrackInfo = source.gradesBaked
                ? .init(track: originalAudioSource.track, formatID: kAudioFormatLinearPCM,
                        sourceFormatDescription: nil,
                        sampleRate: 48_000, channelCount: 2,
                        channelLayout: nil, timeRange: source.videoTimeRange, naturalTimeScale: 48_000)
                : originalAudioSource

            // Decided BEFORE the reader is built. A spatial layout the AAC
            // encoder refuses folds the track down to stereo, and the reader has
            // to be asked for that same channel count — handing a stereo encoder
            // four channels of PCM is not something it can reconcile later.
            let settings = ExportMediaSettings.audioWriterSettings(
                source: audioSource,
                configuration: configuration,
                acceptedBy: writer
            )
            let encodedChannels = settings[AVNumberOfChannelsKey] as? Int ?? audioSource.channelCount

            let output: AVAssetReaderOutput
            let writerSourceFormatHint: CMFormatDescription?
            if source.gradesBaked {
                var readerSettings = ExportMediaSettings.audioReaderSettings()
                readerSettings[AVSampleRateKey] = 48_000
                readerSettings[AVNumberOfChannelsKey] = 2
                let mixed = AVAssetReaderAudioMixOutput(audioTracks: source.audioTracks.map(\.track), audioSettings: readerSettings)
                mixed.audioMix = source.audioMix
                // Match the preview: retimed audio keeps its pitch rather than
                // rising and falling with the rate, unless a clip asked for the
                // tape effect. Preview and export read the same flag off the
                // same clips, so they cannot choose differently.
                mixed.audioTimePitchAlgorithm = Self.pitchAlgorithm(for: source.timelineClips)
                output = mixed
                writerSourceFormatHint = nil
            } else {
                let hasRetimedAudio = source.timelineClips?.contains(where: \.isRetimed) == true
                // Read native PCM when no mixing or retiming is needed. The
                // inspector validates its writer hint separately from the source
                // track's potentially contradictory spatial layout metadata.
                let readerSettings = ExportMediaSettings.audioReaderSettings(
                    sourceFormatID: audioSource.formatID,
                    sourceChannelCount: audioSource.channelCount,
                    encodedChannelCount: encodedChannels,
                    requiresTimePitchProcessing: hasRetimedAudio
                )
                let usesNativePCM = readerSettings == nil
                let track = AVAssetReaderTrackOutput(track: audioSource.track, outputSettings: readerSettings)
                if !usesNativePCM {
                    track.audioTimePitchAlgorithm = Self.pitchAlgorithm(for: source.timelineClips)
                }
                output = track
                writerSourceFormatHint = usesNativePCM ? audioSource.sourceFormatDescription : nil
            }
            output.alwaysCopiesSampleData = false
            guard reader.canAdd(output) else {
                throw GradeLabError.unsupportedExport(
                    String(localized: "Audio track \(index + 1) cannot be decoded for preservation.")
                )
            }
            reader.add(output)

            guard writer.canApply(outputSettings: settings, forMediaType: .audio) else {
                throw GradeLabError.unsupportedExport(
                    String(localized: "Audio track \(index + 1) cannot be preserved as AAC with this configuration.")
                )
            }
            guard encodedChannels <= 2 || settings[AVChannelLayoutKey] != nil else {
                // Belt and braces for the crash above: never hand the input
                // settings it will trap on, whatever `canApply` says.
                throw GradeLabError.unsupportedExport(
                    String(localized: "Audio track \(index + 1) has \(encodedChannels) channels and no layout AAC can carry.")
                )
            }
            let input = AVAssetWriterInput(
                mediaType: .audio,
                outputSettings: settings,
                sourceFormatHint: writerSourceFormatHint
            )
            input.expectsMediaDataInRealTime = false
            // Audio inputs must keep AVAssetWriter's default mediaTimeScale.
            // AAC timing comes from the configured sample rate and the original
            // timestamps on appended audio samples, not a track timescale override.
            guard writer.canAdd(input) else {
                throw GradeLabError.unsupportedExport(
                    String(localized: "Audio track \(index + 1) cannot be added to the output movie.")
                )
            }
            writer.add(input)
            audioPipelines.append(AudioPipeline(
                output: output,
                input: input
            ))
        }

        return MediaPipeline(
            reader: reader,
            writer: writer,
            videoOutput: videoOutput,
            videoInput: videoInput,
            adaptor: adaptor,
            audio: audioPipelines
        )
    }

    private func start(_ pipeline: MediaPipeline, at sourceTime: CMTime) throws {
        guard pipeline.writer.startWriting() else {
            throw writerFailure(pipeline.writer)
        }
        pipeline.writer.startSession(atSourceTime: sourceTime)

        guard pipeline.reader.startReading() else {
            throw readerFailure(pipeline.reader)
        }
        guard pipeline.adaptor.pixelBufferPool != nil else {
            throw GradeLabError.exportFailed(
                String(localized: "The video encoder could not allocate its Metal-compatible frame pool.")
            )
        }
    }

    private func encode(
        pipeline: MediaPipeline,
        source: ExportSourceInfo,
        settings: GradeSettings,
        configuration: ExportConfiguration,
        session: ExportSession,
        onStateChange: StateHandler?
    ) async throws -> ExportProgress {
        var videoIsActive = true
        var audioIsActive = Array(repeating: true, count: pipeline.audio.count)
        var frameCount = 0
        var lastReportedFraction = -Double.infinity
        var finalProgress = ExportProgress.initial(
            totalDuration: source.videoDurationSeconds,
            presentationTime: source.videoTimeRange.start.seconds
        )
        let grade = FrameGrade(settings: settings, bypass: false)
        // The render loop only reads the LUT cache, so every look this export
        // can reach has to be on the GPU before the first frame.
        prepareLooks(settings: settings, source: source)
        // Still normalize timestamps: AVFoundation can emit an extra sample at
        // an edit/gap boundary even when the composition has a fixed cadence.
        let sampler = ExportFrameSampler(output: pipeline.videoOutput, range: source.videoTimeRange,
            fps: configuration.frameRate.value, frameDuration: source.videoComposition?.frameDuration)
        prepareNoiseReduction(settings: settings, source: source)
        prepareRelight(source: source)

        while videoIsActive || audioIsActive.contains(true) {
            try session.checkCancellation()
            try checkIOStatus(reader: pipeline.reader, writer: pipeline.writer)
            var madeProgress = false

            if videoIsActive, pipeline.videoInput.isReadyForMoreMediaData {
                let step = try autoreleasepool {
                    try processNextVideoFrame(
                        sampler: sampler,
                        adaptor: pipeline.adaptor,
                        writer: pipeline.writer,
                        source: source,
                        settings: settings,
                        grade: grade
                    )
                }
                switch step {
                case .appended(let presentationTime):
                    madeProgress = true
                    frameCount += 1
                    finalProgress = progress(
                        presentationTime: presentationTime,
                        sourceRange: source.videoTimeRange,
                        forceComplete: false
                    )
                    if finalProgress.fractionCompleted - lastReportedFraction >= 0.001 {
                        lastReportedFraction = finalProgress.fractionCompleted
                        await onStateChange?(.exporting(finalProgress))
                    }
                    if frameCount.isMultiple(of: 120) {
                        context.flushTextureCache()
                    }
                case .finished:
                    pipeline.videoInput.markAsFinished()
                    videoIsActive = false
                    madeProgress = true
                }
            }

            for index in pipeline.audio.indices where audioIsActive[index] {
                let audio = pipeline.audio[index]
                guard audio.input.isReadyForMoreMediaData else { continue }
                let appended = try autoreleasepool {
                    try processNextAudioSample(
                        output: audio.output,
                        input: audio.input,
                        writer: pipeline.writer,
                        trackNumber: index + 1
                    )
                }
                if appended {
                    madeProgress = true
                } else {
                    audio.input.markAsFinished()
                    audioIsActive[index] = false
                    madeProgress = true
                }
            }

            if !madeProgress {
                try await Task.sleep(nanoseconds: 1_000_000)
            }
        }

        try checkIOStatus(reader: pipeline.reader, writer: pipeline.writer)
        guard pipeline.reader.status == .completed else {
            throw readerFailure(pipeline.reader)
        }
        guard frameCount > 0 else {
            throw GradeLabError.exportFailed(String(localized: "The source video did not contain any decodable frames."))
        }

        finalProgress = progress(
            presentationTime: CMTimeRangeGetEnd(source.videoTimeRange),
            sourceRange: source.videoTimeRange,
            forceComplete: true
        )
        return finalProgress
    }

    /// Loads every creative look referenced by this export, once, up front.
    private func prepareLooks(settings: GradeSettings, source: ExportSourceInfo) {
        var identifiers = Set<String>()
        if let look = settings.advanced?.lut { identifiers.insert(look) }
        for clip in source.timelineClips ?? [] {
            if let look = clip.gradeSettings.advanced?.lut { identifiers.insert(look) }
        }
        for identifier in identifiers { context.luts.prepare(identifier) }
    }

    private func processNextVideoFrame(
        sampler: ExportFrameSampler,
        adaptor: AVAssetWriterInputPixelBufferAdaptor,
        writer: AVAssetWriter,
        source: ExportSourceInfo,
        settings: GradeSettings,
        grade: FrameGrade
    ) throws -> VideoStep {
        // With noise reduction on, frames come through the sliding window,
        // which holds a couple back so the engine can see either side of the
        // one being written. Everything is still decoded exactly once.
        let pulled: (frame: (sample: CMSampleBuffer, time: CMTime), neighbours: [NoiseFrame])?
        if let window = temporalWindow {
            pulled = try window.next { try sampler.next() }
        } else if let next = try sampler.next() {
            pulled = (next, [])
        } else {
            pulled = nil
        }
        guard let pulled else { return .finished }
        let frame = pulled.frame
        let sampleBuffer = frame.sample
        guard CMSampleBufferDataIsReady(sampleBuffer),
              let sourcePixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
            throw GradeLabError.exportFailed(String(localized: "A decoded source frame was unavailable."))
        }

        let presentationTime = frame.time
        // Mask geometry is normalised to the source frame, so the aspect the
        // window is measured in is the encoded frame's — the same number the
        // preview used, which is what keeps the two identical.
        let maskAspect = CGSize(width: source.encodedWidth, height: source.encodedHeight).maskAspect
        // The grade as values, kept alongside the uniform block: noise
        // reduction is not a per-pixel colour transform and so has no place in
        // `GradeUniforms`, but it is authored on the same grade and has to be
        // read from the same clip at the same time.
        var frameSettings = settings
        var activeClipRange: CMTimeRange?
        // The clip and its masks at this moment, for Relight, which reads its
        // lights and depth off the clip rather than off the grade uniforms.
        var relightClip: VideoClip?
        var relightMasks: [MaskedGradeLayer] = []
        var grade = source.gradesBaked ? FrameGrade(settings: .neutral, bypass: true) : source.timelineClips.map { clips in
            let clip = TimelineEditing.activeClip(in: clips, at: presentationTime)
            let frameTime = try? TimelineTime(presentationTime)
            let masks = clip.map { active in
                frameTime.map { active.evaluatedMaskedGrades(at: $0) } ?? active.resolvedMaskedGrades
            } ?? []
            // The same evaluator the preview uses, at the same clip-local time.
            // Export has no animation maths of its own; if it did, the two could
            // disagree, and the only place that would show is the finished file.
            let settings = clip.map { active in
                frameTime.map { active.effectiveGrade(at: $0) } ?? active.gradeSettings
            } ?? .neutral
            frameSettings = settings
            activeClipRange = clip.map {
                CMTimeRange(start: $0.placement.timelineStart.cmTime,
                            duration: $0.placement.duration.cmTime)
            }
            relightClip = clip
            relightMasks = masks
            return FrameGrade(settings: settings, masks: masks,
                              bypass: false, aspect: maskAspect)
        } ?? grade
        if source.gradesBaked { frameSettings = .neutral }
        // The same seed the preview used for this frame, so grain lands in the
        // same places rather than being a different random field.
        grade.uniforms.setGrainSeed(presentationTime.seconds)
        guard presentationTime.isNumeric else {
            throw GradeLabError.exportFailed(String(localized: "A source frame has an invalid presentation timestamp."))
        }
        let sourceFormat = CVPixelBufferGetPixelFormatType(sourcePixelBuffer)
        guard ExportMediaSettings.acceptedReaderFormats(colorMode: source.colorMode).contains(sourceFormat) else {
            throw GradeLabError.unsupportedExport(
                String(localized: "The decoder did not provide the required \(ExportMediaSettings.readerFormatDescription(colorMode: source.colorMode)) video frames.")
            )
        }
        guard CVPixelBufferGetWidth(sourcePixelBuffer) == source.encodedWidth,
              CVPixelBufferGetHeight(sourcePixelBuffer) == source.encodedHeight else {
            throw GradeLabError.unsupportedExport(
                String(localized: "The decoder changed the source dimensions; export stopped instead of resizing silently.")
            )
        }

        guard let pool = adaptor.pixelBufferPool else {
            throw GradeLabError.exportFailed(String(localized: "The video encoder frame pool became unavailable."))
        }
        var optionalDestination: CVPixelBuffer?
        let allocationStatus = CVPixelBufferPoolCreatePixelBuffer(
            kCFAllocatorDefault,
            pool,
            &optionalDestination
        )
        guard allocationStatus == kCVReturnSuccess, let destination = optionalDestination else {
            if allocationStatus == kCVReturnWouldExceedAllocationThreshold {
                throw GradeLabError.exportFailed(String(localized: "The video encoder could not recycle frame memory."))
            }
            throw GradeLabError.exportFailed(String(localized: "The video encoder could not allocate an output frame."))
        }

        // A clip boundary is a cut, and the document already knows where they
        // are, so a neighbour belonging to the next shot is dropped here rather
        // than left to be discovered by comparing pictures. The range is
        // contiguous, so dropping the nearer frame necessarily drops the
        // further one and no gap can open in the window.
        let neighbours = activeClipRange.map { range in
            pulled.neighbours.filter {
                !$0.time.isNumeric || CMTimeRangeContainsTime(range, time: $0.time)
            }
        } ?? pulled.neighbours

        // Noise reduction, then Relight, then the grade — the order every
        // path draws in. Both hand the grade the same representation, so it
        // reads whichever ran last.
        let denoised = try denoise(source: sourcePixelBuffer, neighbours: neighbours,
                                   settings: frameSettings)
        let relit = try relight(
            source: sourcePixelBuffer, denoised: denoised, clip: relightClip,
            at: presentationTime, masks: relightMasks, maskAspect: maskAspect)
        try render(
            source: sourcePixelBuffer,
            destination: destination,
            grade: grade,
            noise: relit ?? denoised
        )
        guard adaptor.append(destination, withPresentationTime: presentationTime) else {
            #if DEBUG
            print("Video append failed at \(presentationTime.seconds)s; writer status \(writer.status.rawValue); format \(CVPixelBufferGetPixelFormatType(destination)); \(CVPixelBufferGetWidth(destination))x\(CVPixelBufferGetHeight(destination)); error: \(String(describing: writer.error))")
            #endif
            if writer.status == .failed { throw writerFailure(writer) }
            if writer.status == .cancelled { throw GradeLabError.exportCancelled }
            throw GradeLabError.exportFailed(String(localized: "The video encoder rejected a processed frame."))
        }
        return .appended(presentationTime)
    }

    private func processNextAudioSample(
        output: AVAssetReaderOutput,
        input: AVAssetWriterInput,
        writer: AVAssetWriter,
        trackNumber: Int
    ) throws -> Bool {
        guard let sampleBuffer = output.copyNextSampleBuffer() else {
            return false
        }
        guard let encoderSample = try AudioExportFormat.sampleForWriter(sampleBuffer) else {
            return true
        }
        guard CMSampleBufferDataIsReady(sampleBuffer) else {
            throw GradeLabError.exportFailed(
                String(localized: "Decoded audio for track \(trackNumber) was unavailable.")
            )
        }
        guard input.append(encoderSample) else {
            if writer.status == .failed {
                throw writerFailure(writer)
            }
            throw GradeLabError.exportFailed(
                String(localized: "The AAC encoder rejected audio from track \(trackNumber).")
            )
        }
        return true
    }

    /// Grades one extended-range linear frame straight into the encoder's 10-bit
    /// 4:2:0 planes.
    ///
    /// One thread per chroma sample, so 4:2:0 subsampling averages the four
    /// graded colours rather than point-sampling one of them, and the luma plane
    /// keeps full resolution.
    private func renderHDRFrame(
        source: MTLTexture,
        destination: CVPixelBuffer,
        grade: FrameGrade
    ) throws {
        guard let hdrPipeline else {
            throw GradeLabError.unsupportedExport(String(localized: "This device could not build the HDR export pipeline."))
        }
        guard CVPixelBufferGetPixelFormatType(destination) == kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange else {
            throw GradeLabError.exportFailed(String(localized: "The encoder frame pool did not provide 10-bit 4:2:0 surfaces."))
        }
        guard let lumaPlane = context.writableTexture(from: destination, pixelFormat: .r16Unorm, plane: 0),
              let chromaPlane = context.writableTexture(from: destination, pixelFormat: .rg16Unorm, plane: 1) else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not map the 10-bit encoder planes."))
        }
        guard let commandBuffer = context.commandQueue.makeCommandBuffer(),
              let encoder = commandBuffer.makeComputeCommandEncoder() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        commandBuffer.label = "GradeLab HDR Export Frame"
        encoder.label = "GradeLab gradeExportHDR"

        var gradeUniforms = grade.uniforms
        // The same transform the preview uses: what is shown is what is written.
        var hdrUniforms = HDRDisplayUniforms()
        encoder.setComputePipelineState(hdrPipeline)
        encoder.setTexture(source, index: 0)
        encoder.setTexture(lumaPlane.texture, index: 1)
        encoder.setTexture(chromaPlane.texture, index: 2)
        encoder.setTexture(context.luts.texture(for: grade.lookIdentifier), index: 3)
        encoder.setTexture(context.curves.texture(for: grade.curves), index: 6)
        encoder.setTexture(context.warps.texture(for: grade.warp), index: 12)
        encoder.setBytes(&gradeUniforms, length: MemoryLayout<GradeUniforms>.stride, index: 0)
        encoder.setBytes(&hdrUniforms, length: MemoryLayout<HDRDisplayUniforms>.stride, index: 1)
        grade.locals.bind(encoder)

        let width = chromaPlane.texture.width
        let height = chromaPlane.texture.height
        let threadWidth = min(hdrPipeline.threadExecutionWidth, width)
        let threadHeight = max(1, min(hdrPipeline.maxTotalThreadsPerThreadgroup / max(threadWidth, 1), height))
        encoder.dispatchThreads(
            MTLSize(width: width, height: height, depth: 1),
            threadsPerThreadgroup: MTLSize(width: threadWidth, height: threadHeight, depth: 1)
        )
        encoder.endEncoding()
        commandBuffer.commit()
        commandBuffer.waitUntilCompleted()
        withExtendedLifetime(lumaPlane) {}
        withExtendedLifetime(chromaPlane) {}

        guard commandBuffer.status == .completed else {
            throw GradeLabError.exportFailed(
                commandBuffer.error.map { String(localized: "HDR frame encoding failed: \($0.localizedDescription)") }
                    ?? String(localized: "HDR frame encoding failed.")
            )
        }
    }

    /// Grades a >8-bit Rec.709 frame straight into 10-bit encoder planes.
    ///
    /// The colour handling is the shared `applyLookAndGrade` — the identical
    /// path an 8-bit SDR export uses — so nothing about the look changes. Only
    /// the output container widens, which is what stops a 10- or 12-bit source
    /// being quietly reduced to 8 bits on the way out.
    private func renderWideSDRFrame(
        luma: MTLTexture,
        chroma: MTLTexture,
        sourcePixelBuffer: CVPixelBuffer,
        destination: CVPixelBuffer,
        grade: FrameGrade
    ) throws {
        guard let sdr10Pipeline else {
            throw GradeLabError.unsupportedExport(String(localized: "This device could not build the 10-bit export pipeline."))
        }
        guard let lumaPlane = context.writableTexture(from: destination, pixelFormat: .r16Unorm, plane: 0),
              let chromaPlane = context.writableTexture(from: destination, pixelFormat: .rg16Unorm, plane: 1) else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not map the 10-bit encoder planes."))
        }
        guard let commandBuffer = context.commandQueue.makeCommandBuffer(),
              let encoder = commandBuffer.makeComputeCommandEncoder() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        commandBuffer.label = "GradeLab 10-bit SDR Export Frame"
        encoder.label = "GradeLab gradeExportSDR10"

        var gradeUniforms = grade.uniforms
        var yuvUniforms = YUVUniforms.make(for: sourcePixelBuffer, fallbackMatrix: "BT.709")
        encoder.setComputePipelineState(sdr10Pipeline)
        encoder.setTexture(luma, index: 0)
        encoder.setTexture(chroma, index: 1)
        encoder.setTexture(context.luts.texture(for: grade.lookIdentifier), index: 3)
        encoder.setTexture(context.curves.texture(for: grade.curves), index: 6)
        encoder.setTexture(context.warps.texture(for: grade.warp), index: 12)
        encoder.setTexture(lumaPlane.texture, index: 4)
        encoder.setTexture(chromaPlane.texture, index: 5)
        encoder.setBytes(&gradeUniforms, length: MemoryLayout<GradeUniforms>.stride, index: 0)
        encoder.setBytes(&yuvUniforms, length: MemoryLayout<YUVUniforms>.stride, index: 1)
        grade.locals.bind(encoder)

        let threadWidth = min(sdr10Pipeline.threadExecutionWidth, chromaPlane.texture.width)
        let threadHeight = max(1, min(sdr10Pipeline.maxTotalThreadsPerThreadgroup / max(threadWidth, 1),
                                      chromaPlane.texture.height))
        encoder.dispatchThreads(
            MTLSize(width: chromaPlane.texture.width, height: chromaPlane.texture.height, depth: 1),
            threadsPerThreadgroup: MTLSize(width: threadWidth, height: threadHeight, depth: 1)
        )
        encoder.endEncoding()
        commandBuffer.commit()
        commandBuffer.waitUntilCompleted()
        withExtendedLifetime(lumaPlane) {}
        withExtendedLifetime(chromaPlane) {}

        guard commandBuffer.status == .completed else {
            throw GradeLabError.exportFailed(
                commandBuffer.error.map { String(localized: "10-bit frame encoding failed: \($0.localizedDescription)") }
                    ?? String(localized: "10-bit frame encoding failed.")
            )
        }
    }

    /// One Apple Log frame to Rec.709 10-bit.
    ///
    /// Deliberately the same three stages as `previewFragmentAppleLog`, in the
    /// same order, so the exported file matches what was on screen.
    private func renderAppleLogFrame(
        luma: MTLTexture,
        chroma: MTLTexture,
        destination: CVPixelBuffer,
        grade: FrameGrade
    ) throws {
        guard let pipeline = appleLogSDR10Pipeline(isLog2: activeColorMode == .appleLog2) else {
            throw GradeLabError.unsupportedExport(
                String(localized: "This device could not build the \(activeColorMode.title) export pipeline."))
        }
        guard let renderingLUT = context.luts.renderingTexture(
            named: AppleLogRendering.rec709LUTResourceName) else {
            // Refused rather than substituted: without Apple's rendering LUT
            // there is no defined display transform, and inventing one would be
            // exactly the guess this pipeline exists to avoid.
            throw GradeLabError.unsupportedExport(
                String(localized: "Apple's Apple Log to Rec.709 rendering LUT could not be loaded, so the export has no defined display transform.")
            )
        }
        guard let lumaPlane = context.writableTexture(from: destination, pixelFormat: .r16Unorm, plane: 0),
              let chromaPlane = context.writableTexture(from: destination, pixelFormat: .rg16Unorm, plane: 1) else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not map the 10-bit encoder planes."))
        }
        if FilmEffectsStage.isActive(grade.uniforms) {
            guard let encodePipeline = effectPipelines["encodeAppleLogFromTexture"] else {
                throw GradeLabError.rendererInitializationFailed
            }
            try renderEffectedFrame(gradeKernel: AppleLogSpecialization.key(
                "gradeToTextureAppleLog", isLog2: activeColorMode == .appleLog2),
                width: luma.width, height: luma.height,
                grade: grade, workingSpace: true, bindSource: { encoder in
                    encoder.setTexture(luma, index: 0); encoder.setTexture(chroma, index: 1)
                }, encode: { encoder, _ in
                    encoder.setTexture(lumaPlane.texture, index: 1); encoder.setTexture(chromaPlane.texture, index: 2)
                    encoder.setTexture(renderingLUT, index: 4)
                }, encodePipeline: encodePipeline, encodeWidth: chromaPlane.texture.width,
                encodeHeight: chromaPlane.texture.height)
            withExtendedLifetime(lumaPlane) {}; withExtendedLifetime(chromaPlane) {}
            return
        }
        guard let commandBuffer = context.commandQueue.makeCommandBuffer(),
              let encoder = commandBuffer.makeComputeCommandEncoder() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        commandBuffer.label = "GradeLab Apple Log Export Frame"
        encoder.label = "GradeLab gradeExportAppleLogSDR10"

        var gradeUniforms = grade.uniforms
        encoder.setComputePipelineState(pipeline)
        encoder.setTexture(luma, index: 0)
        encoder.setTexture(chroma, index: 1)
        encoder.setTexture(context.luts.texture(for: grade.lookIdentifier), index: 3)
        encoder.setTexture(lumaPlane.texture, index: 4)
        encoder.setTexture(chromaPlane.texture, index: 5)
        encoder.setTexture(context.curves.texture(for: grade.curves), index: 6)
        encoder.setTexture(context.warps.texture(for: grade.warp), index: 12)
        encoder.setTexture(renderingLUT, index: 7)
        encoder.setBytes(&gradeUniforms, length: MemoryLayout<GradeUniforms>.stride, index: 0)
        grade.locals.bind(encoder)

        let threadWidth = min(pipeline.threadExecutionWidth, chromaPlane.texture.width)
        let threadHeight = max(1, min(pipeline.maxTotalThreadsPerThreadgroup / max(threadWidth, 1),
                                      chromaPlane.texture.height))
        encoder.dispatchThreads(
            MTLSize(width: chromaPlane.texture.width, height: chromaPlane.texture.height, depth: 1),
            threadsPerThreadgroup: MTLSize(width: threadWidth, height: threadHeight, depth: 1)
        )
        encoder.endEncoding()
        commandBuffer.commit()
        commandBuffer.waitUntilCompleted()
        withExtendedLifetime(lumaPlane) {}
        withExtendedLifetime(chromaPlane) {}
        guard commandBuffer.status == .completed else {
            throw GradeLabError.exportFailed(
                commandBuffer.error.map { String(localized: "Apple Log frame encoding failed: \($0.localizedDescription)") }
                    ?? String(localized: "Apple Log frame encoding failed.")
            )
        }
    }

    /// Spatial finishing effects, shared with the preview so what was seen is
    /// what is written. Built on first use; a project with no effects never
    /// touches any of this.
    private lazy var effectsStage: FilmEffectsStage? = FilmEffectsStage(context: context)
    private var effectSurfaces: (MTLTexture, MTLTexture)?
    private lazy var effectPipelines: [String: MTLComputePipelineState] = {
        var built: [String: MTLComputePipelineState] = [:]
        for name in ["gradeToTextureYUV", "gradeToTextureHDR", "gradeToTextureAppleLog", "encodeAppleLogFromTexture", "effectWriteBGRA",
                     "encodeSDR10FromTexture", "encodeHDRFromTexture",
                     // The two that grade a frame the denoiser has already put
                     // through the input transform: one for the encoded SDR
                     // signal, one for the extended-range working space that
                     // HLG and both Log variants share.
                     "gradeToTextureBGRA", "gradeToTextureWorking"] {
            // Via the specialisation helper: `gradeToTextureAppleLog` carries
            // the Log 2 function constant, so a pipeline built from a plainly
            // named copy of it is rejected by Metal.
            if let state = AppleLogSpecialization.computePipeline(
                name, isLog2: false, library: context.library, device: context.device) {
                built[name] = state
            }
        }
        // The Apple Log 2 input transform for the effected export path.
        if let state = AppleLogSpecialization.computePipeline(
            "gradeToTextureAppleLog", isLog2: true,
            library: context.library, device: context.device) {
            built[AppleLogSpecialization.key("gradeToTextureAppleLog", isLog2: true)] = state
        }
        return built
    }()

    private func effectTextures(width: Int, height: Int) -> (MTLTexture, MTLTexture)? {
        if let existing = effectSurfaces, existing.0.width == width, existing.0.height == height {
            return existing
        }
        let descriptor = MTLTextureDescriptor.texture2DDescriptor(
            pixelFormat: .rgba16Float, width: width, height: height, mipmapped: false)
        descriptor.usage = [.shaderRead, .shaderWrite]
        descriptor.storageMode = .private
        guard let first = context.device.makeTexture(descriptor: descriptor),
              let second = context.device.makeTexture(descriptor: descriptor) else { return nil }
        effectSurfaces = (first, second)
        return (first, second)
    }

    private static func dispatch(
        _ encoder: MTLComputeCommandEncoder, pipeline: MTLComputePipelineState,
        width: Int, height: Int
    ) {
        let threadWidth = max(1, min(pipeline.threadExecutionWidth, width))
        encoder.dispatchThreads(
            MTLSize(width: width, height: height, depth: 1),
            threadsPerThreadgroup: MTLSize(
                width: threadWidth,
                height: max(1, min(pipeline.maxTotalThreadsPerThreadgroup / threadWidth, height)),
                depth: 1))
    }

    /// Grades one frame into a texture, runs the spatial stage, and hands the
    /// finished frame to `encode` for whichever container this export writes.
    ///
    /// The stage is the same object the preview uses, driven by the same
    /// uniforms, so an exported frame and the frame that was on screen go
    /// through identical arithmetic.
    private func renderEffectedFrame(
        gradeKernel: String,
        width: Int,
        height: Int,
        grade: FrameGrade,
        workingSpace: Bool,
        bindSource: (MTLComputeCommandEncoder) -> Void,
        encode: (MTLComputeCommandEncoder, MTLTexture) -> Void,
        encodePipeline: MTLComputePipelineState,
        encodeWidth: Int,
        encodeHeight: Int,
        runsEffects: Bool = true
    ) throws {
        guard let gradePipeline = effectPipelines[gradeKernel],
              let surfaces = effectTextures(width: width, height: height),
              let command = context.commandQueue.makeCommandBuffer() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not prepare the finishing-effects pass."))
        }
        command.label = "GradeLab Export Frame (effects)"
        var gradeUniforms = grade.uniforms
        guard let gradeEncoder = command.makeComputeCommandEncoder() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        gradeEncoder.setComputePipelineState(gradePipeline)
        bindSource(gradeEncoder)
        gradeEncoder.setTexture(surfaces.0, index: 2)
        gradeEncoder.setTexture(context.luts.texture(for: grade.lookIdentifier), index: 3)
        gradeEncoder.setTexture(context.curves.texture(for: grade.curves), index: 6)
        gradeEncoder.setTexture(context.warps.texture(for: grade.warp), index: 12)
        gradeEncoder.setBytes(&gradeUniforms, length: MemoryLayout<GradeUniforms>.stride, index: 0)
        grade.locals.bind(gradeEncoder)
        Self.dispatch(gradeEncoder, pipeline: gradePipeline, width: width, height: height)
        gradeEncoder.endEncoding()

        // Noise reduction takes this route too, and an export with no
        // finishing effect has nothing further to do to the graded frame.
        var finished = surfaces.0
        if runsEffects {
            guard let stage = effectsStage,
                  stage.encode(source: surfaces.0, destination: surfaces.1,
                               grade: gradeUniforms, workingSpace: workingSpace, into: command) else {
                throw GradeLabError.exportFailed(String(localized: "The finishing-effects pass could not be encoded."))
            }
            finished = surfaces.1
        }

        guard let encodeEncoder = command.makeComputeCommandEncoder() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        encodeEncoder.setComputePipelineState(encodePipeline)
        encodeEncoder.setTexture(finished, index: 0)
        encode(encodeEncoder, finished)
        Self.dispatch(encodeEncoder, pipeline: encodePipeline, width: encodeWidth, height: encodeHeight)
        encodeEncoder.endEncoding()

        command.commit()
        command.waitUntilCompleted()
        guard command.status == .completed else {
            throw GradeLabError.exportFailed(
                command.error.map { String(localized: "Frame encoding failed: \($0.localizedDescription)") }
                    ?? String(localized: "Frame encoding failed."))
        }
    }

    // MARK: - Noise reduction

    /// True when any clip in this export asks for temporal noise reduction, and
    /// so when frames have to be held past the read that produced them.
    private static func needsTemporalFrames(settings: GradeSettings, source: ExportSourceInfo) -> Bool {
        guard !source.gradesBaked else { return false }
        let grades = source.timelineClips.map { $0.map(\.gradeSettings) } ?? [settings]
        return grades.contains { $0.advanced?.resolvedNoiseReduction?.temporalIsActive == true }
    }

    /// The widest window this export will need, decided once before the first
    /// frame.
    ///
    /// Once rather than per frame because the window has to be filled ahead of
    /// the frame it serves, and a window that changed size at a clip boundary
    /// would have to see the future to know when to start widening. Taking the
    /// maximum over every clip costs at most two held frames on the clips that
    /// did not need them, and each clip still uses only the neighbours its own
    /// settings ask for.
    private func prepareNoiseReduction(settings: GradeSettings, source: ExportSourceInfo) {
        temporalWindow = nil
        noiseStage = nil
        noiseCapability = nil
        // A baked composition has already been denoised by the compositor, one
        // clip at a time, with each clip's own settings. Doing it again here
        // would denoise a picture that has also been transformed, blended and
        // composited — which is not what any of these numbers describe.
        guard !source.gradesBaked else { return }
        let grades = source.timelineClips.map { $0.map(\.gradeSettings) } ?? [settings]
        let active = grades.compactMap { $0.advanced?.resolvedNoiseReduction }
        guard !active.isEmpty else { return }

        let capability = NoiseReductionCapability.resolve(
            width: source.encodedWidth, height: source.encodedHeight)
        noiseCapability = capability
        noiseStage = NoiseReductionStage(
            context: context, isLog2: source.colorMode == .appleLog2)
        let reaches = active.map { capability.constrained($0).temporalReach }
        let backward = reaches.map(\.backward).max() ?? 0
        let forward = reaches.map(\.forward).max() ?? 0
        guard backward > 0 || forward > 0 else { return }
        temporalWindow = TemporalExportWindow(backward: backward, forward: forward)
    }

    /// Runs the engine over one source frame, or returns nil when this clip
    /// does not ask for it.
    ///
    /// Export always renders at the High Quality configuration whatever the
    /// document's Quality switch says. That switch governs how much the preview
    /// spends to stay interactive; the finished file has no reason to spend
    /// less, and the only thing it changes is the resolution motion is
    /// estimated at — so the export is never a coarser version of what was on
    /// screen, only the same result computed more carefully.
    private func denoise(
        source: CVPixelBuffer,
        neighbours: [NoiseFrame],
        settings: GradeSettings
    ) throws -> MTLTexture? {
        guard let stage = noiseStage,
              let authored = settings.advanced?.resolvedNoiseReduction else { return nil }
        var resolved = noiseCapability?.constrained(authored) ?? authored
        resolved.quality = .high
        guard resolved.isActive else { return nil }
        guard let command = context.commandQueue.makeCommandBuffer() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        command.label = "GradeLab Noise Reduction"
        guard let result = stage.encode(
            current: source, neighbours: neighbours, settings: resolved,
            colorMode: activeColorMode, hdr: HDRDisplayUniforms(),
            fallbackMatrix: "BT.709", into: command) else {
            // Nothing to do for this frame — at the start of a clip a
            // temporal-only setting has no neighbours yet. The frame is written
            // through the ordinary path rather than through a pass that would
            // return it unchanged.
            command.commit()
            return nil
        }
        command.commit()
        command.waitUntilCompleted()
        guard command.status == .completed else {
            throw GradeLabError.exportFailed(
                command.error.map { String(localized: "Noise reduction failed: \($0.localizedDescription)") }
                    ?? String(localized: "Noise reduction failed."))
        }
        return result.texture
    }

    // MARK: - Relight

    /// Makes sure every relit clip has High-quality depth over the whole of
    /// its source range before the first frame is written, analysing whatever
    /// is missing. Returns true when it had to analyse anything.
    ///
    /// Export never draws at Fast and never skips a frame because its depth is
    /// late: a light that shows on screen has to be in the file, at the
    /// quality a file deserves. What the preview already analysed at High is
    /// reused as it is.
    private func prepareRelightDepth(project: VideoProject, onStateChange: StateHandler?) async throws -> Bool {
        var jobs: [RelightAnalysisRequest] = []
        var seen = Set<String>()
        for track in project.timeline.tracks where track.isEnabled {
            for case .video(let clip) in track.items where clip.placement.isEnabled {
                guard clip.gradeSettings.advanced?.resolvedRelight != nil || clip.hasRelightAnimation,
                      let asset = project.assets.first(where: { $0.id == clip.assetID }),
                      let info = relightSources[asset.id],
                      let end = try? clip.sourceRange.end else { continue }
                let first = info.frameIndex(sourceTime: clip.sourceRange.start)
                let last = max(first, info.frameIndex(sourceTime: end) - 1)
                // One job per stretch of source, however many clips show it.
                guard seen.insert("\(info.cacheIdentifier)|\(first)|\(last)").inserted else { continue }
                let coverage = RelightDepthStore.shared.coverage(
                    identifier: info.cacheIdentifier, quality: .high, frames: first...last)
                guard coverage < 0.995 else { continue }
                jobs.append(RelightAnalysisRequest(
                    asset: asset, source: info, sourceRange: clip.sourceRange, startAt: nil,
                    quality: .high, colorMode: project.colorMode))
            }
        }
        guard !jobs.isEmpty else { return false }
        let total = max(jobs.reduce(0) { $0 + $1.sourceRange.duration.seconds }, 0.001)
        var done = 0.0
        await onStateChange?(.analyzing(ExportProgress(
            fractionCompleted: 0, processedDuration: 0, totalDuration: total, presentationTime: 0)))
        for job in jobs {
            try Task.checkCancellation()
            let seconds = job.sourceRange.duration.seconds
            let base = done
            _ = try await RelightAnalyzer.analyze(job, context: context) { progress in
                let processed = base + seconds * progress.fraction
                let state = ExportState.analyzing(ExportProgress(
                    fractionCompleted: processed / total, processedDuration: processed,
                    totalDuration: total, presentationTime: processed))
                Task { @MainActor in onStateChange?(state) }
            }
            done += seconds
        }
        return true
    }

    /// Builds the stage for an export that will need it on the direct path.
    private func prepareRelight(source: ExportSourceInfo) {
        relightStage = nil
        guard !source.gradesBaked,
              source.timelineClips?.contains(where: {
                  $0.gradeSettings.advanced?.resolvedRelight != nil || $0.hasRelightAnimation
              }) == true else { return }
        relightStage = RelightStage(context: context)
    }

    /// Relights one source frame, or returns nil when its clip has no light
    /// here. Always at High, with geometry at full export resolution.
    private func relight(
        source: CVPixelBuffer,
        denoised: MTLTexture?,
        clip: VideoClip?,
        at time: CMTime,
        masks: [MaskedGradeLayer],
        maskAspect: Double
    ) throws -> MTLTexture? {
        guard let stage = relightStage, let clip, let frameTime = try? TimelineTime(time) else { return nil }
        let extendedRange = activeColorMode.isHDR || activeColorMode.isAppleLog
        guard let frame = RelightFrameResolver.resolve(
            clip: clip, at: frameTime, sources: relightSources, preferredQuality: .high,
            colorMode: activeColorMode, extendedRange: extendedRange, masks: masks,
            maskAspect: maskAspect, geometryLongEdge: RelightCapability.exportGeometryLongEdge,
            prefetches: true) else { return nil }
        let input: RelightStageInput
        if let denoised {
            input = .working(denoised)
        } else {
            let mode: RelightPrepareMode
            if CVPixelBufferGetPixelFormatType(source) == kCVPixelFormatType_64RGBAHalf {
                mode = .hlgSignal
            } else {
                mode = activeColorMode.isAppleLog ? .appleLog : .encodedSDR
            }
            input = .pixelBuffer(source, partner: nil, blend: 0, mode: mode)
        }
        guard let command = context.commandQueue.makeCommandBuffer() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        command.label = "GradeLab Relight"
        guard let texture = stage.encode(input, frame: frame, fallbackMatrix: "BT.709", into: command) else {
            command.commit()
            return nil
        }
        command.commit()
        command.waitUntilCompleted()
        guard command.status == .completed else {
            throw GradeLabError.exportFailed(
                command.error.map { String(localized: "Relight failed: \($0.localizedDescription)") } ?? String(localized: "Relight failed."))
        }
        return texture
    }

    /// Grades a denoised frame and hands it to this export's encoder.
    private func renderDenoisedFrame(
        noise: MTLTexture,
        destination destinationPixelBuffer: CVPixelBuffer,
        destinationTextures: PixelBufferTextures,
        isLinearSource: Bool,
        grade: FrameGrade,
        runsEffects: Bool
    ) throws {
        let workingSpace = isLinearSource || activeColorMode.isAppleLog
        let gradeKernel = workingSpace ? "gradeToTextureWorking" : "gradeToTextureBGRA"
        let bindSource: (MTLComputeCommandEncoder) -> Void = { $0.setTexture(noise, index: 0) }
        var hdrUniforms = HDRDisplayUniforms()

        func planes() throws -> (luma: (reference: CVMetalTexture, texture: MTLTexture),
                                 chroma: (reference: CVMetalTexture, texture: MTLTexture)) {
            guard let luma = context.writableTexture(from: destinationPixelBuffer, pixelFormat: .r16Unorm, plane: 0),
                  let chroma = context.writableTexture(from: destinationPixelBuffer, pixelFormat: .rg16Unorm, plane: 1) else {
                throw GradeLabError.exportFailed(String(localized: "Metal could not map the 10-bit encoder planes."))
            }
            return (luma, chroma)
        }
        func pipeline(_ name: String) throws -> MTLComputePipelineState {
            guard let state = effectPipelines[name] else {
                throw GradeLabError.rendererInitializationFailed
            }
            return state
        }

        if activeColorMode.isAppleLog {
            guard let renderingLUT = context.luts.renderingTexture(
                named: AppleLogRendering.rec709LUTResourceName) else {
                throw GradeLabError.unsupportedExport(
                    String(localized: "Apple's Apple Log to Rec.709 rendering LUT could not be loaded, so the export has no defined display transform.")
                )
            }
            let (luma, chroma) = try planes()
            try renderEffectedFrame(
                gradeKernel: gradeKernel, width: noise.width, height: noise.height,
                grade: grade, workingSpace: true, bindSource: bindSource,
                encode: { encoder, _ in
                    encoder.setTexture(luma.texture, index: 1)
                    encoder.setTexture(chroma.texture, index: 2)
                    encoder.setTexture(renderingLUT, index: 4)
                },
                encodePipeline: try pipeline("encodeAppleLogFromTexture"),
                encodeWidth: chroma.texture.width, encodeHeight: chroma.texture.height,
                runsEffects: runsEffects)
            withExtendedLifetime(luma) {}; withExtendedLifetime(chroma) {}
            return
        }

        if isLinearSource {
            let (luma, chroma) = try planes()
            try renderEffectedFrame(
                gradeKernel: gradeKernel, width: noise.width, height: noise.height,
                grade: grade, workingSpace: true, bindSource: bindSource,
                encode: { encoder, _ in
                    encoder.setTexture(luma.texture, index: 1)
                    encoder.setTexture(chroma.texture, index: 2)
                    encoder.setBytes(&hdrUniforms, length: MemoryLayout<HDRDisplayUniforms>.stride, index: 1)
                },
                encodePipeline: try pipeline("encodeHDRFromTexture"),
                encodeWidth: chroma.texture.width, encodeHeight: chroma.texture.height,
                runsEffects: runsEffects)
            withExtendedLifetime(luma) {}; withExtendedLifetime(chroma) {}
            return
        }

        if CVPixelBufferGetPixelFormatType(destinationPixelBuffer) == kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange {
            let (luma, chroma) = try planes()
            try renderEffectedFrame(
                gradeKernel: gradeKernel, width: noise.width, height: noise.height,
                grade: grade, workingSpace: false, bindSource: bindSource,
                encode: { encoder, _ in
                    encoder.setTexture(luma.texture, index: 1)
                    encoder.setTexture(chroma.texture, index: 2)
                },
                encodePipeline: try pipeline("encodeSDR10FromTexture"),
                encodeWidth: chroma.texture.width, encodeHeight: chroma.texture.height,
                runsEffects: runsEffects)
            withExtendedLifetime(luma) {}; withExtendedLifetime(chroma) {}
            return
        }

        guard case .bgra(_, let destination) = destinationTextures.storage else {
            throw GradeLabError.exportFailed(String(localized: "The encoder frame pool did not provide BGRA surfaces."))
        }
        try renderEffectedFrame(
            gradeKernel: gradeKernel, width: noise.width, height: noise.height,
            grade: grade, workingSpace: false, bindSource: bindSource,
            encode: { encoder, _ in encoder.setTexture(destination, index: 1) },
            encodePipeline: try pipeline("effectWriteBGRA"),
            encodeWidth: destination.width, encodeHeight: destination.height,
            runsEffects: runsEffects)
    }

    private func render(
        source sourcePixelBuffer: CVPixelBuffer,
        destination destinationPixelBuffer: CVPixelBuffer,
        grade: FrameGrade,
        noise: MTLTexture? = nil
    ) throws {
        guard let sourceTextures = PixelBufferTextures(
            pixelBuffer: sourcePixelBuffer,
            context: context
        ),
        let destinationTextures = PixelBufferTextures(
            pixelBuffer: destinationPixelBuffer,
            context: context
        ) else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not map an export frame without copying it."))
        }

        let spatialEffects = FilmEffectsStage.isActive(grade.uniforms)

        // A denoised frame has already been through the input transform, so it
        // is graded from the texture the engine produced and written out by
        // whichever encoder this export uses. One branch serves every output
        // format, because past the input transform they differ only in how the
        // finished frame is written.
        if let noise {
            var isLinearSource = false
            if case .linearHalf = sourceTextures.storage { isLinearSource = true }
            try renderDenoisedFrame(
                noise: noise, destination: destinationPixelBuffer,
                destinationTextures: destinationTextures,
                isLinearSource: isLinearSource, grade: grade,
                runsEffects: spatialEffects)
            withExtendedLifetime(sourceTextures) {}
            withExtendedLifetime(destinationTextures) {}
            return
        }

        // HDR: extended-range linear in, 10-bit HLG BT.2020 planes out, with no
        // 8-bit stage anywhere between.
        if case .linearHalf(_, let sourceTexture) = sourceTextures.storage {
            if spatialEffects,
               let encodePipeline = effectPipelines["encodeHDRFromTexture"],
               let lumaPlane = context.writableTexture(from: destinationPixelBuffer, pixelFormat: .r16Unorm, plane: 0),
               let chromaPlane = context.writableTexture(from: destinationPixelBuffer, pixelFormat: .rg16Unorm, plane: 1) {
                var hdrUniforms = HDRDisplayUniforms()
                try renderEffectedFrame(
                    gradeKernel: "gradeToTextureHDR",
                    width: sourceTexture.width, height: sourceTexture.height,
                    grade: grade, workingSpace: true,
                    bindSource: { encoder in
                        encoder.setTexture(sourceTexture, index: 0)
                        encoder.setBytes(&hdrUniforms, length: MemoryLayout<HDRDisplayUniforms>.stride, index: 2)
                    },
                    encode: { encoder, _ in
                        encoder.setTexture(lumaPlane.texture, index: 1)
                        encoder.setTexture(chromaPlane.texture, index: 2)
                        encoder.setBytes(&hdrUniforms, length: MemoryLayout<HDRDisplayUniforms>.stride, index: 1)
                    },
                    encodePipeline: encodePipeline,
                    encodeWidth: chromaPlane.texture.width, encodeHeight: chromaPlane.texture.height)
                withExtendedLifetime(lumaPlane) {}; withExtendedLifetime(chromaPlane) {}
                withExtendedLifetime(sourceTextures) {}
                return
            }
            try renderHDRFrame(
                source: sourceTexture,
                destination: destinationPixelBuffer,
                grade: grade
            )
            withExtendedLifetime(sourceTextures) {}
            return
        }

        let luma: MTLTexture
        let chroma: MTLTexture
        switch sourceTextures.storage {
        case .biPlanar(_, let lumaTexture, _, let chromaTexture):
            luma = lumaTexture
            chroma = chromaTexture
        case .bgra, .linearHalf:
            throw GradeLabError.unsupportedExport(String(localized: "Export requires an NV12 decoder surface."))
        }

        var yuvForEffects = YUVUniforms.make(for: sourcePixelBuffer, fallbackMatrix: "BT.709")
        let sourceWidth = CVPixelBufferGetWidth(sourcePixelBuffer)
        let sourceHeight = CVPixelBufferGetHeight(sourcePixelBuffer)
        let bindYUV: (MTLComputeCommandEncoder) -> Void = { encoder in
            encoder.setTexture(luma, index: 0)
            encoder.setTexture(chroma, index: 1)
            encoder.setBytes(&yuvForEffects, length: MemoryLayout<YUVUniforms>.stride, index: 1)
        }

        // Apple Log: its own input transform and Apple's rendering LUT on the
        // way out. Checked before the wide-SDR branch below, which would
        // otherwise claim these frames — they are the same 10-bit YCbCr surface
        // and differ only in what the code values mean.
        if activeColorMode.isAppleLog {
            try renderAppleLogFrame(
                luma: luma, chroma: chroma,
                destination: destinationPixelBuffer,
                grade: grade
            )
            withExtendedLifetime(sourceTextures) {}
            return
        }

        // Wide SDR: same grading, written as 10-bit rather than reduced to 8.
        if CVPixelBufferGetPixelFormatType(destinationPixelBuffer) == kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange {
            if spatialEffects,
               let encodePipeline = effectPipelines["encodeSDR10FromTexture"],
               let lumaPlane = context.writableTexture(from: destinationPixelBuffer, pixelFormat: .r16Unorm, plane: 0),
               let chromaPlane = context.writableTexture(from: destinationPixelBuffer, pixelFormat: .rg16Unorm, plane: 1) {
                try renderEffectedFrame(
                    gradeKernel: "gradeToTextureYUV",
                    width: sourceWidth, height: sourceHeight,
                    grade: grade, workingSpace: false,
                    bindSource: bindYUV,
                    encode: { encoder, _ in
                        encoder.setTexture(lumaPlane.texture, index: 1)
                        encoder.setTexture(chromaPlane.texture, index: 2)
                    },
                    encodePipeline: encodePipeline,
                    encodeWidth: chromaPlane.texture.width, encodeHeight: chromaPlane.texture.height)
                withExtendedLifetime(lumaPlane) {}; withExtendedLifetime(chromaPlane) {}
                withExtendedLifetime(sourceTextures) {}
                return
            }
            try renderWideSDRFrame(
                luma: luma, chroma: chroma,
                sourcePixelBuffer: sourcePixelBuffer,
                destination: destinationPixelBuffer,
                grade: grade
            )
            withExtendedLifetime(sourceTextures) {}
            return
        }

        let destination: MTLTexture
        switch destinationTextures.storage {
        case .bgra(_, let texture):
            destination = texture
        case .biPlanar, .linearHalf:
            throw GradeLabError.exportFailed(String(localized: "The encoder frame pool did not provide BGRA surfaces."))
        }

        if spatialEffects, let encodePipeline = effectPipelines["effectWriteBGRA"] {
            try renderEffectedFrame(
                gradeKernel: "gradeToTextureYUV",
                width: sourceWidth, height: sourceHeight,
                grade: grade, workingSpace: false,
                bindSource: bindYUV,
                encode: { encoder, _ in encoder.setTexture(destination, index: 1) },
                encodePipeline: encodePipeline,
                encodeWidth: destination.width, encodeHeight: destination.height)
            withExtendedLifetime(sourceTextures) {}
            withExtendedLifetime(destinationTextures) {}
            return
        }

        guard let commandBuffer = context.commandQueue.makeCommandBuffer(),
              let encoder = commandBuffer.makeComputeCommandEncoder() else {
            throw GradeLabError.exportFailed(String(localized: "Metal could not create an export command buffer."))
        }
        commandBuffer.label = "GradeLab Export Frame"
        encoder.label = "GradeLab gradeExportBGRA"

        var gradeUniforms = grade.uniforms
        var yuvUniforms = YUVUniforms.make(for: sourcePixelBuffer, fallbackMatrix: "BT.709")
        encoder.setComputePipelineState(computePipeline)
        encoder.setTexture(luma, index: 0)
        encoder.setTexture(chroma, index: 1)
        encoder.setTexture(destination, index: 2)
        encoder.setTexture(context.luts.texture(for: grade.lookIdentifier), index: 3)
        encoder.setTexture(context.curves.texture(for: grade.curves), index: 6)
        encoder.setTexture(context.warps.texture(for: grade.warp), index: 12)
        encoder.setBytes(
            &gradeUniforms,
            length: MemoryLayout<GradeUniforms>.stride,
            index: 0
        )
        encoder.setBytes(
            &yuvUniforms,
            length: MemoryLayout<YUVUniforms>.stride,
            index: 1
        )
        grade.locals.bind(encoder)

        let threadWidth = computePipeline.threadExecutionWidth
        let threadHeight = max(1, computePipeline.maxTotalThreadsPerThreadgroup / threadWidth)
        encoder.dispatchThreads(
            MTLSize(width: destination.width, height: destination.height, depth: 1),
            threadsPerThreadgroup: MTLSize(width: threadWidth, height: threadHeight, depth: 1)
        )
        encoder.endEncoding()
        commandBuffer.commit()
        commandBuffer.waitUntilCompleted()

        guard commandBuffer.status == .completed else {
            #if DEBUG
            if let error = commandBuffer.error {
                print("Metal export frame failed: \(error)")
            }
            #endif
            throw GradeLabError.exportFailed(String(localized: "Metal could not process a video frame."))
        }
    }

    private func progress(
        presentationTime: CMTime,
        sourceRange: CMTimeRange,
        forceComplete: Bool
    ) -> ExportProgress {
        let elapsedTime = max(0, CMTimeSubtract(presentationTime, sourceRange.start).seconds)
        let duration = max(sourceRange.duration.seconds, 0)
        let fraction = forceComplete || duration == 0 ? 1 : min(elapsedTime / duration, 1)
        return ExportProgress(
            fractionCompleted: fraction,
            processedDuration: min(elapsedTime, duration),
            totalDuration: duration,
            presentationTime: presentationTime.seconds
        )
    }

    private func checkIOStatus(reader: AVAssetReader, writer: AVAssetWriter) throws {
        switch reader.status {
        case .failed:
            throw readerFailure(reader)
        case .cancelled:
            throw GradeLabError.exportCancelled
        default:
            break
        }

        switch writer.status {
        case .failed:
            throw writerFailure(writer)
        case .cancelled:
            throw GradeLabError.exportCancelled
        default:
            break
        }
    }

    private func readerFailure(_ reader: AVAssetReader) -> GradeLabError {
        #if DEBUG
        if let error = reader.error {
            print("Asset reader failed: \(error)")
        }
        #endif
        return .exportFailed(String(localized: "The source media could not be decoded completely."))
    }

    private func writerFailure(_ writer: AVAssetWriter) -> GradeLabError {
        #if DEBUG
        if let error = writer.error {
            print("Asset writer failed: \(error)")
        }
        #endif
        if ExportStorage.isOutOfSpace(writer.error) {
            return .insufficientStorage
        }
        return .exportFailed(String(localized: "The video encoder could not finish the exported movie."))
    }

    private func resolve(_ error: Error, session: ExportSession) -> GradeLabError {
        if session.isCancelled || error is CancellationError {
            return .exportCancelled
        }
        if ExportStorage.isOutOfSpace(error) { return .insufficientStorage }
        if let error = error as? GradeLabError {
            return error
        }
        #if DEBUG
        print("Unexpected export failure: \(error)")
        #endif
        return .exportFailed(String(localized: "The graded video could not be exported."))
    }

    private func makeDestinationURL(_ requestedURL: URL?, configuration: ExportConfiguration) throws -> URL {
        let url = requestedURL ?? FileManager.default.temporaryDirectory
            .appendingPathComponent("GradeLab-\(UUID().uuidString)")
            .appendingPathExtension(configuration.resolvedContainer.fileExtension)
        guard url.isFileURL else {
            throw GradeLabError.exportFailed(String(localized: "The export destination must be a local file URL."))
        }
        guard url.pathExtension.lowercased() == configuration.resolvedContainer.fileExtension else {
            throw GradeLabError.unsupportedExport(
                String(localized: "The destination extension must match the selected container.")
            )
        }
        guard !FileManager.default.fileExists(atPath: url.path) else {
            throw GradeLabError.exportFailed(
                String(localized: "A file already exists at the selected export destination.")
            )
        }
        return url
    }

    private func install(_ session: ExportSession) throws {
        stateLock.lock()
        defer { stateLock.unlock() }
        guard activeSession == nil else {
            throw GradeLabError.exportFailed(String(localized: "Another export is already in progress."))
        }
        activeSession = session
    }

    private func removeActiveSession(ifMatching session: ExportSession) {
        stateLock.lock()
        if activeSession === session {
            activeSession = nil
        }
        stateLock.unlock()
    }

    private func removeIncompleteOutput(at url: URL) async {
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        for attempt in 0..<3 {
            do {
                try FileManager.default.removeItem(at: url)
                return
            } catch {
                if attempt < 2 {
                    try? await Task.sleep(nanoseconds: 20_000_000)
                } else {
                    #if DEBUG
                    print("Could not remove incomplete export at \(url.path): \(error)")
                    #endif
                }
            }
        }
    }
}

private struct MediaPipeline {
    let reader: AVAssetReader
    let writer: AVAssetWriter
        let videoOutput: AVAssetReaderOutput
    let videoInput: AVAssetWriterInput
    let adaptor: AVAssetWriterInputPixelBufferAdaptor
    let audio: [AudioPipeline]
}

private struct AudioPipeline {
    let output: AVAssetReaderOutput
    let input: AVAssetWriterInput
}

private enum VideoStep {
    case appended(CMTime)
    case finished
}

private final class ExportSession: @unchecked Sendable {
    let outputURL: URL

    private let lock = NSLock()
    /// Where the reader and writer are torn down — never the calling thread.
    ///
    /// `cancelReading()` and `cancelWriting()` both block until AVFoundation has
    /// stopped its in-flight work, and on a composited timeline that work is a
    /// whole 4K frame: several Metal passes, the still decodes behind the image
    /// overlays, and the text and shape layers on top. Cancel used to make those
    /// two calls straight from the main actor, so tapping Cancel froze the UI
    /// for as long as the teardown took — and because the export loop was
    /// appending to the same writer from another thread while it ran, sometimes
    /// it never came back at all.
    ///
    /// Serial on purpose: a second teardown runs after the first has finished,
    /// by which time the statuses below already read `.cancelled` and it does
    /// nothing, so overlapping cancels cannot reach AVFoundation at once.
    private let teardownQueue = DispatchQueue(label: "GradeLab.export.teardown", qos: .userInitiated)
    private var cancellationRequested = false
    private var completed = false
    /// True only while `finishWriting()` is closing the file.
    private var finishing = false
    private var reader: AVAssetReader?
    private var writer: AVAssetWriter?

    init(outputURL: URL) {
        self.outputURL = outputURL
    }

    var isCancelled: Bool {
        lock.lock()
        let result = cancellationRequested
        lock.unlock()
        return result
    }

    func attach(reader: AVAssetReader, writer: AVAssetWriter) {
        lock.lock()
        self.reader = reader
        self.writer = writer
        let shouldCancel = cancellationRequested
        lock.unlock()

        if shouldCancel { tearDownIO() }
    }

    func checkCancellation() throws {
        if isCancelled || Task.isCancelled {
            throw GradeLabError.exportCancelled
        }
    }

    /// Records the cancel, then releases the caller.
    ///
    /// The flag is what actually ends the export: the frame loop reads it every
    /// iteration and unwinds through its own error path, which is also what
    /// deletes the partial file. Stopping the reader and writer is cleanup that
    /// follows, so no caller — least of all the main actor — waits on it.
    func requestCancellation() {
        lock.lock()
        cancellationRequested = true
        lock.unlock()
        tearDownIO()
    }

    /// Teardown from the export's own failure path, for the errors that are not
    /// cancellations.
    func cancelIO() {
        tearDownIO()
    }

    /// Claims the window in which the writer closes the file, or refuses it
    /// because a cancel already landed.
    ///
    /// `cancelWriting()` arriving inside `finishWriting()` can leave the
    /// completion handler uncalled, and awaiting a callback that never comes is
    /// a hang with nothing left to interrupt it. While this window is open a
    /// cancel only sets the flag; the check after the file closes sees it and
    /// throws, and the finished file is removed like any other partial output.
    func beginFinishing() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !cancellationRequested else { return false }
        finishing = true
        return true
    }

    func endFinishing() {
        lock.lock()
        let cancelled = cancellationRequested
        finishing = false
        lock.unlock()
        // A cancel that arrived mid-close was deliberately not acted on. Now
        // that the writer is done with the file, it can be.
        if cancelled { tearDownIO() }
    }

    func markCompleted() {
        lock.lock()
        completed = true
        finishing = false
        lock.unlock()
    }

    private func tearDownIO() {
        lock.lock()
        let reader = self.reader
        let writer = self.writer
        let skip = completed || finishing
        lock.unlock()

        guard !skip else { return }
        teardownQueue.async {
            // Both calls are only legal once their object has started, and both
            // are no-ops once it has stopped, so each is gated on its own status
            // rather than on a flag of ours that could disagree with it.
            if reader?.status == .reading { reader?.cancelReading() }
            if writer?.status == .writing { writer?.cancelWriting() }
        }
    }
}

extension VideoExporter {
    /// Which time-pitch algorithm a timeline's audio should be read through.
    ///
    /// Preview and export both call this rather than each spelling the choice
    /// out, because the one place a disagreement between them would show is the
    /// finished file.
    static func pitchAlgorithm(for clips: [VideoClip]?) -> AVAudioTimePitchAlgorithm {
        let wantsVarispeed = clips?.contains { $0.resolvedRemap.audioBehaviour == .followWithPitch } ?? false
        return wantsVarispeed ? .varispeed : .spectral
    }
}
