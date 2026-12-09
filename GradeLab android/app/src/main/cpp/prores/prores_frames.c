// Direct encoding of the final Media3 framebuffer and original Camera2 samples.
#include <jni.h>
#include <GLES3/gl3.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/display.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>

typedef struct {
    AVCodecContext *codec;
    AVFrame *picture;
    AVPacket *packet;
    void *rows;
    int color;
} FrameEncoder;

typedef struct {
    AVFormatContext *format;
    AVPacket *packet;
    int started;
    int failed;
    int fast_start;
    int64_t duration;
} MovWriter;

static const AVRational microseconds = {1, 1000000};
static const AVRational video_time_base = {1, 60000};
enum { Rec709, Hlg, Pq, P3 };

static enum AVColorPrimaries primaries(int color) {
    return color == P3 ? AVCOL_PRI_SMPTE432 : color == Rec709 ? AVCOL_PRI_BT709 : AVCOL_PRI_BT2020;
}

static enum AVColorTransferCharacteristic transfer(int color) {
    switch (color) {
        case Hlg: return AVCOL_TRC_ARIB_STD_B67;
        case Pq: return AVCOL_TRC_SMPTE2084;
        case P3: return AVCOL_TRC_IEC61966_2_1;
        default: return AVCOL_TRC_BT709;
    }
}

static enum AVColorSpace matrix(int color) {
    return color == Hlg || color == Pq ? AVCOL_SPC_BT2020_NCL : AVCOL_SPC_BT709;
}

static int fail(JNIEnv *env, int status, const char *operation) {
    char detail[AV_ERROR_MAX_STRING_SIZE];
    char message[160];
    av_strerror(status, detail, sizeof(detail));
    snprintf(message, sizeof(message), "%s: %s", operation, detail);
    if (!(*env)->ExceptionCheck(env)) {
        jclass exception = (*env)->FindClass(env, "java/io/IOException");
        if (exception) (*env)->ThrowNew(env, exception, message);
    }
    return 0;
}

static void free_encoder(FrameEncoder *state) {
    if (!state) return;
    avcodec_free_context(&state->codec);
    av_frame_free(&state->picture);
    av_packet_free(&state->packet);
    free(state->rows);
    free(state);
}

JNIEXPORT jlong JNICALL Java_com_aftab_gradelab_editor_ProResFrames_openEncoder(
        JNIEnv *env, jobject self, jint width, jint height, jdouble fps, jint profile, jint color) {
    const AVCodec *codec = avcodec_find_encoder_by_name("prores_ks");
    if (!codec || width <= 0 || height <= 0 || width % 2 || height % 2 || fps < 1 || fps > 240 ||
        profile < 0 || profile > 3 || color < Rec709 || color > P3)
        return fail(env, AVERROR(EINVAL), "ProRes format");
    FrameEncoder *state = calloc(1, sizeof(*state));
    if (!state) return fail(env, AVERROR(ENOMEM), "ProRes encoder");
    state->codec = avcodec_alloc_context3(codec);
    state->picture = av_frame_alloc();
    state->packet = av_packet_alloc();
    state->color = color;
    int status = AVERROR(ENOMEM);
    if (!state->codec || !state->picture || !state->packet) goto failed;
    AVCodecContext *encoder = state->codec;
    encoder->width = width;
    encoder->height = height;
    encoder->pix_fmt = AV_PIX_FMT_YUV422P10LE;
    encoder->time_base = video_time_base;
    encoder->framerate = av_d2q(fps, 100000);
    encoder->profile = profile;
    encoder->color_primaries = primaries(color);
    encoder->color_trc = transfer(color);
    encoder->colorspace = matrix(color);
    encoder->color_range = AVCOL_RANGE_MPEG;
    encoder->bits_per_raw_sample = 10;
    // Slice threads can finish a picture in parallel without buffering later frames.
    encoder->thread_type = FF_THREAD_SLICE;
    encoder->thread_count = 4;
    if ((status = av_opt_set_int(encoder->priv_data, "profile", profile, 0)) < 0 ||
        (status = avcodec_open2(encoder, codec, NULL)) < 0) goto failed;
    AVFrame *frame = state->picture;
    frame->width = width;
    frame->height = height;
    frame->format = encoder->pix_fmt;
    frame->color_primaries = encoder->color_primaries;
    frame->color_trc = encoder->color_trc;
    frame->colorspace = encoder->colorspace;
    frame->color_range = encoder->color_range;
    if ((status = av_frame_get_buffer(frame, 0)) < 0) goto failed;
    return (jlong)(intptr_t)state;

failed:
    free_encoder(state);
    return fail(env, status, "Open ProRes encoder");
}

static jbyteArray encode_frame(JNIEnv *env, FrameEncoder *state, int64_t pts) {
    state->picture->pts = av_rescale_q(pts, microseconds, state->codec->time_base);
    int result = avcodec_send_frame(state->codec, state->picture);
    if (result >= 0) result = avcodec_receive_packet(state->codec, state->packet);
    if (result < 0) {
        fail(env, result, "Encode ProRes frame");
        return NULL;
    }
    AVPacket *packet = state->packet;
    jbyteArray output = (*env)->NewByteArray(env, packet->size);
    if (output) (*env)->SetByteArrayRegion(env, output, 0, packet->size, (jbyte *)packet->data);
    av_packet_unref(packet);
    return output;
}

static float sample(const void *pixels, int component, int hdr) {
    const float value = hdr ? ((const float *)pixels)[component] : ((const uint8_t *)pixels)[component] / 255.0f;
    return fminf(fmaxf(value, 0.0f), 1.0f);
}

JNIEXPORT jbyteArray JNICALL Java_com_aftab_gradelab_editor_ProResFrames_encodeFramebuffer(
        JNIEnv *env, jobject self, jlong handle, jlong pts) {
    FrameEncoder *state = (FrameEncoder *)(intptr_t)handle;
    AVFrame *frame = state->picture;
    int status = av_frame_make_writable(frame);
    if (status < 0) {
        fail(env, status, "Prepare ProRes frame");
        return NULL;
    }
    const int hdr = state->color == Hlg || state->color == Pq;
    const int width = frame->width, height = frame->height;
    const int stripe = 32;
    if (!state->rows) state->rows = malloc((size_t)width * stripe * 4 * (hdr ? sizeof(float) : 1));
    if (!state->rows) {
        fail(env, AVERROR(ENOMEM), "Read graded frame");
        return NULL;
    }
    const float kr = hdr ? 0.2627f : 0.2126f;
    const float kb = hdr ? 0.0593f : 0.0722f;
    const float kg = 1 - kr - kb;
    const float uscale = 224.0f / (1 - kb);
    const float vscale = 224.0f / (1 - kr);
    for (int bottom = 0; bottom < height; bottom += stripe) {
        int rows = FFMIN(stripe, height - bottom);
        glReadPixels(0, bottom, width, rows, GL_RGBA, hdr ? GL_FLOAT : GL_UNSIGNED_BYTE, state->rows);
        if (glGetError() != GL_NO_ERROR) {
            fail(env, AVERROR(EIO), "Read graded framebuffer");
            return NULL;
        }
        for (int y = 0; y < rows; ++y) {
            int row = height - 1 - bottom - y;
            uint16_t *dst_y = (uint16_t *)(frame->data[0] + row * frame->linesize[0]);
            uint16_t *dst_u = (uint16_t *)(frame->data[1] + row * frame->linesize[1]);
            uint16_t *dst_v = (uint16_t *)(frame->data[2] + row * frame->linesize[2]);
            for (int x = 0; x < width; x += 2) {
                int offset = (y * width + x) * 4;
                float r0 = sample(state->rows, offset, hdr), r1 = sample(state->rows, offset + 4, hdr);
                float g0 = sample(state->rows, offset + 1, hdr), g1 = sample(state->rows, offset + 5, hdr);
                float b0 = sample(state->rows, offset + 2, hdr), b1 = sample(state->rows, offset + 6, hdr);
                float l0 = kr * r0 + kg * g0 + kb * b0;
                float l1 = kr * r1 + kg * g1 + kb * b1;
                dst_y[x] = (uint16_t)(64.5f + 876 * l0);
                dst_y[x + 1] = (uint16_t)(64.5f + 876 * l1);
                dst_u[x / 2] = (uint16_t)(512.5f + uscale * (b0 + b1 - l0 - l1));
                dst_v[x / 2] = (uint16_t)(512.5f + vscale * (r0 + r1 - l0 - l1));
            }
        }
    }
    return encode_frame(env, state, pts);
}

JNIEXPORT jbyteArray JNICALL Java_com_aftab_gradelab_editor_ProResFrames_encodeCameraYuv(
        JNIEnv *env, jobject self, jlong handle, jobject y, jobject u, jobject v,
        jint yr, jint ur, jint vr, jint yp, jint up, jint vp, jlong pts, jboolean full_range) {
    FrameEncoder *state = (FrameEncoder *)(intptr_t)handle;
    AVFrame *frame = state->picture;
    jobject planes[] = {y, u, v};
    const int strides[] = {yr, ur, vr};
    const int pixel[] = {yp, up, vp};
    int status = av_frame_make_writable(frame);
    if (status < 0) {
        fail(env, status, "Prepare camera frame");
        return NULL;
    }
    // Camera2 YUV_420_888 carries video-range samples. Replicate the chroma
    // row into 4:2:2 without interpreting its code values as RGB.
    for (int plane = 0; plane < 3; ++plane) {
        const uint8_t *source = (*env)->GetDirectBufferAddress(env, planes[plane]);
        int columns = plane ? frame->width / 2 : frame->width;
        int rows = plane ? (frame->height + 1) / 2 : frame->height;
        jlong required = (jlong)(rows - 1) * strides[plane] + (jlong)(columns - 1) * pixel[plane] + 1;
        if (!source || strides[plane] <= 0 || pixel[plane] <= 0 ||
                required > (*env)->GetDirectBufferCapacity(env, planes[plane])) {
            fail(env, AVERROR(EINVAL), "Read camera YUV planes");
            return NULL;
        }
        for (int row = 0; row < frame->height; ++row) {
            uint16_t *destination = (uint16_t *)(frame->data[plane] + row * frame->linesize[plane]);
            const uint8_t *line = source + (plane ? row / 2 : row) * strides[plane];
            const int span = plane ? 896 : 876;
            for (int x = 0; x < columns; ++x) {
                const int value = line[x * pixel[plane]];
                destination[x] = full_range ? (uint16_t)(64 + (value * span + 127) / 255) : (uint16_t)(value << 2);
            }
        }
    }
    return encode_frame(env, state, pts);
}

JNIEXPORT void JNICALL Java_com_aftab_gradelab_editor_ProResFrames_closeEncoder(
        JNIEnv *env, jobject self, jlong handle) {
    free_encoder((FrameEncoder *)(intptr_t)handle);
}

JNIEXPORT jlong JNICALL Java_com_aftab_gradelab_editor_ProResFrames_openMovie(
        JNIEnv *env, jobject self, jbyteArray path, jboolean fast_start, jlong duration) {
    jsize length = (*env)->GetArrayLength(env, path);
    char *destination = calloc(length + 1, 1);
    MovWriter *state = calloc(1, sizeof(*state));
    int result = AVERROR(ENOMEM);
    if (!destination || !state) goto failed;
    (*env)->GetByteArrayRegion(env, path, 0, length, (jbyte *)destination);
    result = avformat_alloc_output_context2(&state->format, NULL, "mov", destination);
    if (result < 0) goto failed;
    state->packet = av_packet_alloc();
    if (!state->packet) {
        result = AVERROR(ENOMEM);
        goto failed;
    }
    result = avio_open(&state->format->pb, destination, AVIO_FLAG_WRITE);
    if (result < 0) goto failed;
    state->fast_start = fast_start;
    state->duration = duration;
    free(destination);
    return (jlong)(intptr_t)state;

failed:
    if (state) {
        av_packet_free(&state->packet);
        if (state->format) avformat_free_context(state->format);
    }
    free(state);
    free(destination);
    return fail(env, result, "Open ProRes movie");
}

JNIEXPORT jint JNICALL Java_com_aftab_gradelab_editor_ProResFrames_addVideo(
        JNIEnv *env, jobject self, jlong handle, jint width, jint height, jdouble fps,
        jint profile, jint color, jint rotation) {
    MovWriter *state = (MovWriter *)(intptr_t)handle;
    AVStream *stream = avformat_new_stream(state->format, NULL);
    if (!stream) return fail(env, AVERROR(ENOMEM), "Add video track");
    stream->time_base = video_time_base;
    stream->avg_frame_rate = av_d2q(fps, 100000);
    AVCodecParameters *p = stream->codecpar;
    const uint32_t tags[] = {MKTAG('a','p','c','o'), MKTAG('a','p','c','s'),
        MKTAG('a','p','c','n'), MKTAG('a','p','c','h')};
    p->codec_type = AVMEDIA_TYPE_VIDEO;
    p->codec_id = AV_CODEC_ID_PRORES;
    p->codec_tag = tags[profile];
    p->format = AV_PIX_FMT_YUV422P10LE;
    p->width = width;
    p->height = height;
    p->bits_per_raw_sample = 10;
    p->profile = profile;
    p->color_primaries = primaries(color);
    p->color_trc = transfer(color);
    p->color_space = matrix(color);
    p->color_range = AVCOL_RANGE_MPEG;
    if (rotation) {
        AVPacketSideData *side = av_packet_side_data_new(&p->coded_side_data, &p->nb_coded_side_data,
            AV_PKT_DATA_DISPLAYMATRIX, 9 * sizeof(int32_t), 0);
        if (!side) return fail(env, AVERROR(ENOMEM), "Write video orientation");
        av_display_rotation_set((int32_t *)side->data, rotation);
    }
    return stream->index;
}

JNIEXPORT jint JNICALL Java_com_aftab_gradelab_editor_ProResFrames_addAac(
        JNIEnv *env, jobject self, jlong handle, jint rate, jint channels, jbyteArray config) {
    MovWriter *state = (MovWriter *)(intptr_t)handle;
    jsize size = (*env)->GetArrayLength(env, config);
    if (rate <= 0 || channels <= 0 || size <= 0) return fail(env, AVERROR(EINVAL), "AAC configuration");
    AVStream *stream = avformat_new_stream(state->format, NULL);
    if (!stream) return fail(env, AVERROR(ENOMEM), "Add audio track");
    stream->time_base = (AVRational){1, rate};
    AVCodecParameters *p = stream->codecpar;
    p->codec_type = AVMEDIA_TYPE_AUDIO;
    p->codec_id = AV_CODEC_ID_AAC;
    p->sample_rate = rate;
    p->frame_size = 1024;
    av_channel_layout_default(&p->ch_layout, channels);
    p->extradata = av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!p->extradata) return fail(env, AVERROR(ENOMEM), "Write AAC configuration");
    p->extradata_size = size;
    (*env)->GetByteArrayRegion(env, config, 0, size, (jbyte *)p->extradata);
    return stream->index;
}

JNIEXPORT void JNICALL Java_com_aftab_gradelab_editor_ProResFrames_write(
        JNIEnv *env, jobject self, jlong handle, jint track, jbyteArray data, jlong pts, jboolean key) {
    MovWriter *state = (MovWriter *)(intptr_t)handle;
    if (state->failed) return;
    AVFormatContext *format = state->format;
    int status = 0;
    if (!state->started) {
        AVDictionary *options = NULL;
        av_dict_set(&options, "movflags", state->fast_start ? "+faststart+write_colr" : "+write_colr", 0);
        status = avformat_write_header(format, &options);
        av_dict_free(&options);
        if (status < 0) goto failed;
        state->started = 1;
    }
    AVStream *stream = format->streams[track];
    jsize size = (*env)->GetArrayLength(env, data);
    status = av_new_packet(state->packet, size);
    if (status < 0) goto failed;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte *)state->packet->data);
    if ((*env)->ExceptionCheck(env)) {
        status = AVERROR(EIO);
        goto failed;
    }
    state->packet->pts = state->packet->dts = av_rescale_q(pts, microseconds, stream->time_base);
    int video = stream->codecpar->codec_type == AVMEDIA_TYPE_VIDEO;
    int64_t duration = video ? av_rescale_q(1, av_inv_q(stream->avg_frame_rate), microseconds)
        : av_rescale(1024, 1000000, stream->codecpar->sample_rate);
    if (state->duration > 0 && state->duration > pts) duration = FFMIN(duration, state->duration - pts);
    state->packet->duration = FFMAX(1, av_rescale_q(duration, microseconds, stream->time_base));
    state->packet->stream_index = track;
    state->packet->flags = key || video ? AV_PKT_FLAG_KEY : 0;
    status = av_interleaved_write_frame(format, state->packet);
    if (status < 0) goto failed;
    return;

failed:
    state->failed = 1;
    av_packet_unref(state->packet);
    fail(env, status, "Write ProRes movie");
}

JNIEXPORT void JNICALL Java_com_aftab_gradelab_editor_ProResFrames_closeMovie(
        JNIEnv *env, jobject self, jlong handle) {
    MovWriter *state = (MovWriter *)(intptr_t)handle;
    int status = state->started && !state->failed ? av_write_trailer(state->format) : 0;
    int close_status = avio_closep(&state->format->pb);
    avformat_free_context(state->format);
    av_packet_free(&state->packet);
    free(state);
    if (status < 0 || close_status < 0) fail(env, status < 0 ? status : close_status, "Finish ProRes movie");
}
