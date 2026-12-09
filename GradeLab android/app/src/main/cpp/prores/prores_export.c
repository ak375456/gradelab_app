#include "prores_export.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/display.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>
#include <libavutil/pixdesc.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>

typedef struct {
    AVFormatContext *input;
    AVFormatContext *output;
    AVCodecContext *decoder;
    AVCodecContext *encoder;
    AVCodecContext *audio_decoder;
    AVCodecContext *audio_encoder;
    SwrContext *resampler;
    AVAudioFifo *audio_fifo;
    AVStream *input_video;
    AVStream *input_audio;
    AVStream *output_video;
    AVStream *output_audio;
    AVFrame *decoded;
    AVFrame *converted;
    AVFrame *decoded_audio;
    AVPacket *packet;
    AVPacket *encoded;
    struct SwsContext *scaler;
    int64_t audio_pts;
    int64_t last_pts;
    int64_t frame_duration;
    int convert_p3;
    float decode_p3[4096];
    float encode_709[4096];
    ProResProgress progress;
    void *opaque;
} Export;

static int cancelled(void *opaque) {
    Export *state = opaque;
    return state->progress && !state->progress(state->opaque, -1);
}

static int report(Export *state, int percent) {
    return !state->progress || state->progress(state->opaque, percent) ? 0 : AVERROR_EXIT;
}

static const AVPacketSideData *display_matrix(const AVCodecParameters *parameters) {
    return av_packet_side_data_get(parameters->coded_side_data, parameters->nb_coded_side_data,
                                   AV_PKT_DATA_DISPLAYMATRIX);
}

static int copy_display_metadata(const AVCodecParameters *source, AVCodecParameters *destination, int proxy) {
    const enum AVPacketSideDataType types[] = {
        AV_PKT_DATA_DISPLAYMATRIX, AV_PKT_DATA_MASTERING_DISPLAY_METADATA, AV_PKT_DATA_CONTENT_LIGHT_LEVEL,
    };
    const size_t count = proxy ? 1 : FF_ARRAY_ELEMS(types);
    for (size_t i = 0; i < count; i++) {
        const enum AVPacketSideDataType type = types[i];
        const AVPacketSideData *entry = av_packet_side_data_get(source->coded_side_data, source->nb_coded_side_data, type);
        if (!entry || (type == AV_PKT_DATA_DISPLAYMATRIX && entry->size != 9 * sizeof(int32_t))) continue;
        AVPacketSideData *copy = av_packet_side_data_new(&destination->coded_side_data,
            &destination->nb_coded_side_data, type, entry->size, 0);
        if (!copy) return AVERROR(ENOMEM);
        memcpy(copy->data, entry->data, entry->size);
    }
    return 0;
}

static int configure_proxy(AVCodecContext *encoder, int edge) {
    const int longest = FFMAX(encoder->width, encoder->height);
    if (edge < 2 || encoder->width < 2 || encoder->height < 2) return AVERROR(EINVAL);
    if (longest > edge) {
        encoder->width = (int) av_rescale(encoder->width, edge, longest);
        encoder->height = (int) av_rescale(encoder->height, edge, longest);
    }
    encoder->width = FFMAX(2, encoder->width & ~1);
    encoder->height = FFMAX(2, encoder->height & ~1);
    encoder->pix_fmt = AV_PIX_FMT_YUV420P10LE;
    encoder->profile = 2;
    encoder->bits_per_raw_sample = 10;
    // Matrix coefficients describe how the Log samples are packed. GradeLab
    // retains the original Apple Log gamut and transfer with the project asset.
    encoder->color_primaries = AVCOL_PRI_BT2020;
    encoder->colorspace = AVCOL_SPC_BT2020_NCL;
    encoder->color_trc = AVCOL_TRC_UNSPECIFIED;
    encoder->gop_size = (int) av_clip64(av_rescale(encoder->framerate.num, 1, 2LL * encoder->framerate.den), 1, 32);
    encoder->bit_rate = av_clip64((int64_t) encoder->width * encoder->height * 8, 500000, 35000000);
    encoder->rc_max_rate = FFMIN(encoder->bit_rate * 2, 40000000);
    encoder->rc_buffer_size = (int) encoder->rc_max_rate;
    int result = av_opt_set(encoder->priv_data, "deadline", "good", 0);
    if (result >= 0) result = av_opt_set_int(encoder->priv_data, "cpu-used", 5, 0);
    if (result >= 0) result = av_opt_set_int(encoder->priv_data, "row-mt", 1, 0);
    if (result >= 0) result = av_opt_set_int(encoder->priv_data, "lag-in-frames", 0, 0);
    if (result >= 0) result = av_opt_set_int(encoder->priv_data, "crf", 14, 0);
    return result;
}

static int nearest_sample_rate(const AVCodecContext *encoder, int requested) {
    const int *rates = NULL;
    int res = avcodec_get_supported_config(encoder, NULL, AV_CODEC_CONFIG_SAMPLE_RATE, 0, (const void **) &rates, NULL);
    if (res < 0 || !rates || !rates[0]) return requested;
    int best = rates[0];
    for (const int *rate = rates + 1; *rate; rate++) {
        if (abs(requested - *rate) < abs(requested - best)) best = *rate;
    }
    return best;
}

static int open_audio_encoder(Export *state) {
    AVCodecParameters *source = state->input_audio->codecpar;
    const AVCodec *reader = avcodec_find_decoder(source->codec_id);
    const AVCodec *writer = avcodec_find_encoder(AV_CODEC_ID_AAC);
    if (!reader || !writer) return AVERROR(ENOSYS);
    AVCodecContext *decoder = state->audio_decoder = avcodec_alloc_context3(reader);
    AVCodecContext *encoder = state->audio_encoder = avcodec_alloc_context3(writer);
    if (!decoder || !encoder) return AVERROR(ENOMEM);
    int result = avcodec_parameters_to_context(decoder, source);
    if (result < 0) return result;
    decoder->pkt_timebase = state->input_audio->time_base;
    if ((result = avcodec_open2(decoder, reader, NULL)) < 0) return result;
    int channels = decoder->ch_layout.nb_channels;
    if (channels < 1 || decoder->sample_rate < 1) return AVERROR_INVALIDDATA;
    if (decoder->ch_layout.order != AV_CHANNEL_ORDER_UNSPEC) {
        if ((result = av_channel_layout_copy(&encoder->ch_layout, &decoder->ch_layout)) < 0) return result;
    } else {
        av_channel_layout_default(&encoder->ch_layout, channels);
    }
    encoder->sample_rate = nearest_sample_rate(encoder, decoder->sample_rate);
    encoder->time_base = (AVRational) {1, encoder->sample_rate};
    encoder->sample_fmt = AV_SAMPLE_FMT_FLTP;
    encoder->bit_rate = FFMIN(320000, 128000 * (int64_t) channels);
    encoder->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    if ((result = avcodec_open2(encoder, writer, NULL)) < 0) return result;
    state->audio_fifo = av_audio_fifo_alloc(encoder->sample_fmt, channels, encoder->frame_size);
    state->decoded_audio = av_frame_alloc();
    state->audio_pts = AV_NOPTS_VALUE;
    return state->audio_fifo && state->decoded_audio ? 0 : AVERROR(ENOMEM);
}

static int add_audio(Export *state, int proxy) {
    int index = av_find_best_stream(state->input, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (index == AVERROR_STREAM_NOT_FOUND) return 0;
    if (index < 0) return index;
    state->input_audio = state->input->streams[index];
    AVStream *output = state->output_audio = avformat_new_stream(state->output, NULL);
    if (!output) return AVERROR(ENOMEM);
    if (proxy && state->input_audio->codecpar->codec_id != AV_CODEC_ID_AAC) {
        int result = open_audio_encoder(state);
        if (result < 0) return result;
        output->time_base = state->audio_encoder->time_base;
        return avcodec_parameters_from_context(output->codecpar, state->audio_encoder);
    }
    int result = avcodec_parameters_copy(output->codecpar, state->input_audio->codecpar);
    output->codecpar->codec_tag = 0;
    output->time_base = state->input_audio->time_base;
    return result;
}

static int begin(Export *state, const char *source, const char *destination, int hq, int fast_start,
                 int proxy_edge) {
    int result;
    state->input = avformat_alloc_context();
    if (!state->input) return AVERROR(ENOMEM);
    AVIOInterruptCB interrupt = { cancelled, state };
    state->input->interrupt_callback = interrupt;
    if ((result = avformat_open_input(&state->input, source, NULL, NULL)) < 0) return result;
    if ((result = avformat_find_stream_info(state->input, NULL)) < 0) return result;

    const AVCodec *reader = NULL;
    int video_index = av_find_best_stream(state->input, AVMEDIA_TYPE_VIDEO, -1, -1, &reader, 0);
    if (video_index < 0) return video_index;
    state->input_video = state->input->streams[video_index];
    const AVCodecParameters *source_video = state->input_video->codecpar;

    const AVCodec *writer = avcodec_find_encoder_by_name(proxy_edge ? "libvpx-vp9" : "prores_ks");
    if (!writer) return AVERROR_ENCODER_NOT_FOUND;
    state->decoder = avcodec_alloc_context3(reader);
    state->encoder = avcodec_alloc_context3(writer);
    if (!state->decoder || !state->encoder) return AVERROR(ENOMEM);
    if ((result = avcodec_parameters_to_context(state->decoder, source_video)) < 0) return result;
    state->decoder->pkt_timebase = state->input_video->time_base;
    // Bound the number of full-sized decoded pictures retained by frame threading.
    state->decoder->thread_count = 2;
    if ((result = avcodec_open2(state->decoder, reader, NULL)) < 0) return result;

    if ((result = avformat_alloc_output_context2(&state->output, NULL, proxy_edge ? "mp4" : "mov", destination)) < 0)
        return result;
    state->output->interrupt_callback = interrupt;
    AVCodecContext *encoder = state->encoder;
    encoder->width = source_video->width;
    encoder->height = source_video->height;
    encoder->pix_fmt = AV_PIX_FMT_YUV422P10LE;
    encoder->time_base = state->input_video->time_base;
    encoder->framerate = av_guess_frame_rate(state->input, state->input_video, NULL);
    if (encoder->framerate.num < 1 || encoder->framerate.den < 1) {
        encoder->framerate = (AVRational) {30, 1};
    }
    encoder->sample_aspect_ratio = source_video->sample_aspect_ratio;
    encoder->color_primaries = source_video->color_primaries;
    encoder->color_trc = source_video->color_trc;
    encoder->colorspace = source_video->color_space;
    // MOV nclc has no full-range bit. Normalize the samples to video range.
    encoder->color_range = AVCOL_RANGE_MPEG;
    encoder->thread_count = 4;
    encoder->flags |= AV_CODEC_FLAG_FRAME_DURATION;
    if (proxy_edge) {
        result = configure_proxy(encoder, abs(proxy_edge));
        if (result >= 0 && proxy_edge < 0) {
            // Camera originals are tagged independently of the preview. Convert
            // the camera editing copy into the editor's Rec.709 working space.
            state->convert_p3 = source_video->color_primaries == AVCOL_PRI_SMPTE432;
            encoder->color_primaries = AVCOL_PRI_BT709;
            encoder->color_trc = AVCOL_TRC_BT709;
            encoder->colorspace = AVCOL_SPC_BT709;
            av_opt_set_int(encoder->priv_data, "crf", 10, 0);
            if (state->convert_p3) {
                for (int i = 0; i < 4096; ++i) {
                    float x = i / 4095.0f;
                    state->decode_p3[i] = x <= .04045f ? x / 12.92f : powf((x + .055f) / 1.055f, 2.4f);
                    state->encode_709[i] = x < .018f ? 4.5f * x : 1.099f * powf(x, .45f) - .099f;
                }
            }
        }
    } else {
        result = av_opt_set(encoder->priv_data, "profile", hq ? "hq" : "standard", 0);
    }
    if (result < 0) return result;
    if (state->output->oformat->flags & AVFMT_GLOBALHEADER) encoder->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    if ((result = avcodec_open2(encoder, writer, NULL)) < 0) return result;

    state->output_video = avformat_new_stream(state->output, NULL);
    if (!state->output_video) return AVERROR(ENOMEM);
    state->output_video->time_base = encoder->time_base;
    state->output_video->avg_frame_rate = encoder->framerate;
    state->output_video->sample_aspect_ratio = encoder->sample_aspect_ratio;
    if ((result = avcodec_parameters_from_context(state->output_video->codecpar, encoder)) < 0) return result;
    if ((result = copy_display_metadata(source_video, state->output_video->codecpar, proxy_edge != 0)) < 0)
        return result;
    if ((result = add_audio(state, proxy_edge != 0)) < 0) return result;

    state->packet = av_packet_alloc();
    state->encoded = av_packet_alloc();
    state->decoded = av_frame_alloc();
    state->converted = av_frame_alloc();
    if (!state->packet || !state->encoded || !state->decoded || !state->converted) return AVERROR(ENOMEM);
    state->converted->format = encoder->pix_fmt;
    state->converted->width = encoder->width;
    state->converted->height = encoder->height;
    state->converted->color_primaries = encoder->color_primaries;
    state->converted->color_trc = encoder->color_trc;
    state->converted->colorspace = encoder->colorspace;
    state->converted->color_range = encoder->color_range;
    state->converted->sample_aspect_ratio = encoder->sample_aspect_ratio;
    if ((result = av_frame_get_buffer(state->converted, 0)) < 0) return result;
    state->last_pts = AV_NOPTS_VALUE;
    state->frame_duration = FFMAX(av_rescale_q(1, av_inv_q(encoder->framerate), encoder->time_base), 1);

    if ((result = avio_open2(&state->output->pb, destination, AVIO_FLAG_WRITE, &interrupt, NULL)) < 0) return result;
    AVDictionary *options = NULL;
    // The encoder keeps the source color matrix and transfer, including HLG/PQ.
    result = av_dict_set(&options, "movflags", fast_start ? "+write_colr+faststart" : "+write_colr", 0);
    if (result >= 0) result = avformat_write_header(state->output, &options);
    av_dict_free(&options);
    return result;
}

static int encode(Export *state, AVCodecContext *encoder, AVStream *output, const AVFrame *frame) {
    int result = avcodec_send_frame(encoder, frame);
    if (result < 0) return result;
    while ((result = avcodec_receive_packet(encoder, state->encoded)) >= 0) {
        av_packet_rescale_ts(state->encoded, encoder->time_base, output->time_base);
        state->encoded->stream_index = output->index;
        state->encoded->pos = -1;
        result = av_interleaved_write_frame(state->output, state->encoded);
        av_packet_unref(state->encoded);
        if (result < 0) return result;
    }
    return result == AVERROR(EAGAIN) || result == AVERROR_EOF ? 0 : result;
}

static void limit_yuv_range(AVFrame *frame) {
    const int chroma_height = frame->format == AV_PIX_FMT_YUV420P10LE ? frame->height / 2 : frame->height;
    for (int plane = 0; plane < 3; plane++) {
        const int rows = plane == 0 ? frame->height : chroma_height;
        const int columns = plane == 0 ? frame->width : frame->width / 2;
        const unsigned span = plane == 0 ? 876 : 896;
        for (int y = 0; y < rows; y++) {
            uint16_t *row = (uint16_t *) (frame->data[plane] + y * frame->linesize[plane]);
            for (int x = 0; x < columns; x++) row[x] = (uint16_t) (64 + (row[x] * span + 511) / 1023);
        }
    }
}

static float color_lookup(const float *table, float signal) {
    return table[(int)(fminf(fmaxf(signal, 0), 1) * 4095 + .5f)];
}

static void p3_camera_to_709(Export *state, AVFrame *image) {
    for (int y = 0; y < image->height; y += 2) {
        uint16_t *y0 = (uint16_t *)(image->data[0] + y * image->linesize[0]);
        uint16_t *y1 = (uint16_t *)(image->data[0] + (y + 1) * image->linesize[0]);
        uint16_t *u = (uint16_t *)(image->data[1] + y / 2 * image->linesize[1]);
        uint16_t *v = (uint16_t *)(image->data[2] + y / 2 * image->linesize[2]);
        for (int x = 0; x < image->width; x += 2) {
            const float cb = (u[x / 2] - 512) / 896.0f, cr = (v[x / 2] - 512) / 896.0f;
            float sum_u = 0, sum_v = 0;
            uint16_t *block[] = { y0 + x, y0 + x + 1, y1 + x, y1 + x + 1 };
            for (int i = 0; i < 4; ++i) {
                const float l = (*block[i] - 64) / 876.0f;
                const float r = color_lookup(state->decode_p3, l + 1.5748f * cr);
                const float g = color_lookup(state->decode_p3, l - .187324f * cb - .468124f * cr);
                const float b = color_lookup(state->decode_p3, l + 1.8556f * cb);
                const float rr = color_lookup(state->encode_709, 1.22494f * r - .22494f * g);
                const float gg = color_lookup(state->encode_709, -.042057f * r + 1.042057f * g);
                const float bb = color_lookup(state->encode_709, -.019638f * r - .078636f * g + 1.098274f * b);
                const float yy = .2126f * rr + .7152f * gg + .0722f * bb;
                *block[i] = (uint16_t)(64.5f + 876 * yy);
                sum_u += (bb - yy) / 1.8556f;
                sum_v += (rr - yy) / 1.5748f;
            }
            u[x / 2] = (uint16_t)(512.5f + 224 * sum_u);
            v[x / 2] = (uint16_t)(512.5f + 224 * sum_v);
        }
    }
}

static int convert(Export *state) {
    const AVFrame *in = state->decoded;
    AVFrame *out = state->converted;
    state->scaler = sws_getCachedContext(state->scaler, in->width, in->height, in->format,
        out->width, out->height, out->format, SWS_BICUBIC, NULL, NULL, NULL);
    if (!state->scaler) return AVERROR(ENOMEM);
    const int space = out->colorspace == AVCOL_SPC_BT2020_NCL ? SWS_CS_BT2020 :
        (out->colorspace == AVCOL_SPC_SMPTE170M || out->colorspace == AVCOL_SPC_BT470BG ? SWS_CS_ITU601 : SWS_CS_ITU709);
    const int *matrix = sws_getCoefficients(space);
    const int full_range = in->color_range == AVCOL_RANGE_JPEG ||
        (in->color_range == AVCOL_RANGE_UNSPECIFIED && state->decoder->color_range == AVCOL_RANGE_JPEG);
    // Swscale's unscaled planar YUV fast path can skip range conversion.
    int result = sws_setColorspaceDetails(state->scaler, matrix, full_range, matrix, full_range, 0, 1 << 16, 1 << 16);
    if (result < 0) return result;
    if ((result = av_frame_make_writable(out)) < 0) return result;
    result = sws_scale(state->scaler, (const uint8_t *const *)in->data, in->linesize, 0, in->height,
                       out->data, out->linesize);
    if (result < 0) return result;
    if (result != out->height) return AVERROR_INVALIDDATA;
    if (full_range) limit_yuv_range(out);
    if (state->convert_p3) p3_camera_to_709(state, out);
    int64_t pts = in->best_effort_timestamp;
    if (pts == AV_NOPTS_VALUE || (state->last_pts != AV_NOPTS_VALUE && pts <= state->last_pts)) {
        pts = state->last_pts == AV_NOPTS_VALUE ? 0 : state->last_pts + state->frame_duration;
    }
    out->pts = state->last_pts = pts;
    out->duration = in->duration > 0 ? in->duration : state->frame_duration;
    int64_t duration = state->input_video->duration;
    if (duration > 0) {
        int64_t start = state->input_video->start_time;
        if (start == AV_NOPTS_VALUE) start = 0;
        int percent = (int) FFMIN(99, av_rescale(FFMAX(pts - start, 0), 100, duration));
        if ((result = report(state, percent)) < 0) return result;
    }
    return encode(state, state->encoder, state->output_video, out);
}

static int decode(Export *state, const AVPacket *packet) {
    int result = avcodec_send_packet(state->decoder, packet);
    if (result < 0) return result;
    while ((result = avcodec_receive_frame(state->decoder, state->decoded)) >= 0) {
        result = convert(state);
        av_frame_unref(state->decoded);
        if (result < 0) return result;
    }
    return result == AVERROR(EAGAIN) || result == AVERROR_EOF ? 0 : result;
}

static AVFrame *audio_frame(const AVCodecContext *encoder, int samples) {
    AVFrame *frame = av_frame_alloc();
    if (!frame) return NULL;
    frame->format = encoder->sample_fmt;
    frame->sample_rate = encoder->sample_rate;
    frame->nb_samples = samples;
    if (av_channel_layout_copy(&frame->ch_layout, &encoder->ch_layout) < 0 || av_frame_get_buffer(frame, 0) < 0) {
        av_frame_free(&frame);
    }
    return frame;
}

static int write_audio(Export *state, int finishing) {
    AVCodecContext *encoder = state->audio_encoder;
    int ready;
    while ((ready = av_audio_fifo_size(state->audio_fifo)) >= encoder->frame_size || (finishing && ready > 0)) {
        if (cancelled(state)) return AVERROR_EXIT;
        int samples = FFMIN(ready, encoder->frame_size);
        AVFrame *frame = audio_frame(encoder, samples);
        if (!frame) return AVERROR(ENOMEM);
        int count = av_audio_fifo_read(state->audio_fifo, (void **) frame->extended_data, samples);
        frame->pts = state->audio_pts;
        state->audio_pts += samples;
        int result = count == samples ? encode(state, encoder, state->output_audio, frame) : AVERROR_INVALIDDATA;
        av_frame_free(&frame);
        if (result < 0) return result;
    }
    return 0;
}

static int convert_audio(Export *state, const AVFrame *frame) {
    AVCodecContext *encoder = state->audio_encoder;
    if (!state->resampler) {
        if (!frame) return 0;
        AVChannelLayout layout = {0};
        if (frame->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC) {
            av_channel_layout_default(&layout, frame->ch_layout.nb_channels);
        } else {
            int result = av_channel_layout_copy(&layout, &frame->ch_layout);
            if (result < 0) return result;
        }
        int result = swr_alloc_set_opts2(&state->resampler, &encoder->ch_layout, encoder->sample_fmt, encoder->sample_rate,
            &layout, frame->format, frame->sample_rate, 0, NULL);
        av_channel_layout_uninit(&layout);
        if (result < 0) return result;
        if ((result = swr_init(state->resampler)) < 0) return result;
        state->audio_pts = frame->best_effort_timestamp == AV_NOPTS_VALUE ? 0 :
            av_rescale_q(frame->best_effort_timestamp, state->input_audio->time_base, encoder->time_base);
    }
    int capacity = swr_get_out_samples(state->resampler, frame ? frame->nb_samples : 0);
    if (capacity <= 0) return capacity;
    AVFrame *converted = audio_frame(encoder, capacity);
    if (!converted) return AVERROR(ENOMEM);
    const uint8_t **input = frame ? (const uint8_t **) frame->extended_data : NULL;
    int result = swr_convert(state->resampler, converted->extended_data, capacity, input, frame ? frame->nb_samples : 0);
    if (result > 0) {
        const int samples = result;
        result = av_audio_fifo_write(state->audio_fifo, (void **) converted->extended_data, samples);
        if (result >= 0 && result != samples) result = AVERROR_INVALIDDATA;
    }
    av_frame_free(&converted);
    if (result < 0) return result;
    return write_audio(state, 0);
}

static int decode_audio(Export *state, const AVPacket *packet) {
    int result = avcodec_send_packet(state->audio_decoder, packet);
    if (result < 0) return result;
    while ((result = avcodec_receive_frame(state->audio_decoder, state->decoded_audio)) >= 0) {
        result = convert_audio(state, state->decoded_audio);
        av_frame_unref(state->decoded_audio);
        if (result < 0) return result;
    }
    return result == AVERROR(EAGAIN) || result == AVERROR_EOF ? 0 : result;
}

static int transcode(Export *state) {
    int result = report(state, 0);
    if (result < 0) return result;
    while ((result = av_read_frame(state->input, state->packet)) >= 0) {
        if (cancelled(state)) return AVERROR_EXIT;
        int stream = state->packet->stream_index;
        if (stream == state->input_video->index) {
            result = decode(state, state->packet);
        } else if (state->input_audio && stream == state->input_audio->index) {
            if (state->audio_decoder) {
                result = decode_audio(state, state->packet);
            } else {
                av_packet_rescale_ts(state->packet, state->input_audio->time_base, state->output_audio->time_base);
                state->packet->stream_index = state->output_audio->index;
                state->packet->pos = -1;
                result = av_interleaved_write_frame(state->output, state->packet);
            }
        }
        av_packet_unref(state->packet);
        if (result < 0) return result;
    }
    if (result != AVERROR_EOF) return result;
    if ((result = decode(state, NULL)) < 0) return result;
    if ((result = encode(state, state->encoder, state->output_video, NULL)) < 0) return result;
    if (state->audio_decoder) {
        if ((result = decode_audio(state, NULL)) < 0) return result;
        if ((result = convert_audio(state, NULL)) < 0) return result;
        if ((result = write_audio(state, 1)) < 0) return result;
        if ((result = encode(state, state->audio_encoder, state->output_audio, NULL)) < 0) return result;
    }
    if (state->last_pts == AV_NOPTS_VALUE) return AVERROR_INVALIDDATA;
    if (cancelled(state)) return AVERROR_EXIT;
    if ((result = av_write_trailer(state->output)) < 0) return result;
    return report(state, 100);
}

static int convert_file(const char *source, const char *destination, int hq, int fast_start,
                        int proxy_edge, ProResProgress progress, void *opaque) {
    Export state = { .progress = progress, .opaque = opaque };
    int result = begin(&state, source, destination, hq, fast_start, proxy_edge);
    if (result >= 0) result = transcode(&state);
    sws_freeContext(state.scaler);
    av_frame_free(&state.decoded);
    av_frame_free(&state.converted);
    av_frame_free(&state.decoded_audio);
    av_packet_free(&state.packet);
    av_packet_free(&state.encoded);
    avcodec_free_context(&state.decoder);
    avcodec_free_context(&state.encoder);
    avcodec_free_context(&state.audio_decoder);
    avcodec_free_context(&state.audio_encoder);
    av_audio_fifo_free(state.audio_fifo);
    swr_free(&state.resampler);
    avformat_close_input(&state.input);
    if (state.output) {
        int close_result = avio_closep(&state.output->pb);
        if (result >= 0 && close_result < 0) result = close_result;
        avformat_free_context(state.output);
    }
    return result;
}

int gradelab_prores_export(const char *source, const char *destination, int hq, int fast_start,
                           ProResProgress progress, void *opaque) {
    return convert_file(source, destination, hq, fast_start, 0, progress, opaque);
}

int gradelab_log_proxy(const char *source, const char *destination, int max_long_edge,
                       ProResProgress progress, void *opaque) {
    if (max_long_edge < 2) return AVERROR(EINVAL);
    return convert_file(source, destination, 0, 0, max_long_edge, progress, opaque);
}

int gradelab_log_proxy_available(void) {
    return avcodec_find_encoder_by_name("libvpx-vp9") != NULL;
}

int gradelab_camera_proxy(const char *source, const char *destination, int max_long_edge,
                          ProResProgress progress, void *opaque) {
    if (max_long_edge < 2) return AVERROR(EINVAL);
    return convert_file(source, destination, 0, 0, -max_long_edge, progress, opaque);
}

int gradelab_prores_inspect(const char *path, int64_t info[ProResInfoCount]) {
    AVFormatContext *file = NULL;
    int result = avformat_open_input(&file, path, NULL, NULL);
    if (result < 0) return result;
    result = av_find_best_stream(file, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (result >= 0) {
        AVStream *stream = file->streams[result];
        const AVCodecParameters *parameters = stream->codecpar;
        if (parameters->codec_id != AV_CODEC_ID_PRORES) {
            result = AVERROR_INVALIDDATA;
        } else {
            const AVPacketSideData *matrix = display_matrix(parameters);
            const double rotation = matrix && matrix->size == 9 * sizeof(int32_t) ?
                av_display_rotation_get((const int32_t *) matrix->data) : 0;
            const int transposed = isfinite(rotation) && fabs(fmod(rotation, 180)) > 45 &&
                fabs(fmod(rotation, 180)) < 135;
            AVRational fps = av_guess_frame_rate(file, stream, NULL);
            info[ProResWidth] = transposed ? parameters->height : parameters->width;
            info[ProResHeight] = transposed ? parameters->width : parameters->height;
            info[ProResRateNumerator] = fps.num;
            info[ProResRateDenominator] = fps.den;
            info[ProResFourcc] = parameters->codec_tag;
            info[ProResColorPrimaries] = parameters->color_primaries;
            info[ProResColorTransfer] = parameters->color_trc;
            result = 0;
        }
    }
    avformat_close_input(&file);
    return result;
}
