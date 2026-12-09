package androidx.media3.effect;

import static androidx.media3.common.ColorInfo.isTransferHdr;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Matrix;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Effect;
import androidx.media3.common.Format;
import androidx.media3.common.FrameInfo;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.VideoCompositorSettings;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.VideoFrameProcessor;
import androidx.media3.common.util.GlProgram;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.UnstableApi;
import com.google.common.collect.ImmutableList;
import java.util.List;

/** Color and texture interfaces called by the pinned Media3 compositor integration. */
@UnstableApi
public final class GradeLabHdrPipeline {
  public interface Settings extends VideoCompositorSettings {
    @Nullable ColorInfo hdrOutputColor();
  }

  public interface LogSource extends Effect {
    boolean hasAppleLog();
    @Nullable Boolean appleLogFullRange();
  }

  private static final class LogInput {
    @Nullable final Boolean fullRange;
    final int lumaBitdepth;
    final int chromaBitdepth;

    LogInput(@Nullable Boolean fullRange, FrameInfo frame) {
      this.fullRange = fullRange;
      int fallback = MimeTypes.VIDEO_H264.equals(frame.format.sampleMimeType) ? 8 : 10;
      ColorInfo color = frame.format.colorInfo;
      lumaBitdepth = color != null && color.lumaBitdepth >= 8 ? color.lumaBitdepth : fallback;
      chromaBitdepth = color != null && color.chromaBitdepth >= 8 ? color.chromaBitdepth : fallback;
    }
  }

  private static final ThreadLocal<LogInput> logInput = new ThreadLocal<>();

  @Nullable private static LogSource findLogSource(List<Effect> effects) {
    for (Effect effect : effects) {
      if (effect instanceof LogSource && ((LogSource) effect).hasAppleLog()) {
        return (LogSource) effect;
      }
    }
    return null;
  }

  // Media3 validates standard transfer functions before configuring the custom Log sampler.
  public static ColorInfo logValidationInputColor(ColorInfo input, List<Effect> effects) {
    return findLogSource(effects) != null ? ColorInfo.SDR_BT709_LIMITED : input;
  }

  // Media3 parses MP4 vpcC into codec-private bytes without filling Format.codecs.
  // Supply the profile used for capability checks, so Profile 2 never selects a Profile 0 decoder.
  public static Format withVp9Profile(Format format) {
    if (format.codecs != null || !MimeTypes.VIDEO_VP9.equals(format.sampleMimeType)
        || format.initializationData.isEmpty()) {
      return format;
    }
    byte[] data = format.initializationData.get(0);
    int profile = -1;
    int level = -1;
    for (int position = 0; position + 2 < data.length; ) {
      int id = data[position++] & 0xff;
      int length = data[position++] & 0xff;
      if (length > data.length - position) return format;
      if (length == 1) {
        if (id == 1) profile = data[position] & 0xff;
        if (id == 2) level = data[position] & 0xff;
      }
      position += length;
    }
    if (profile < 0 || profile > 3 || level <= 0) return format;
    return format.buildUpon().setCodecs("vp09." + profile + "." + level).build();
  }

  public static void switchInput(InputSwitcher switcher, int type, FrameInfo frame, List<Effect> effects)
      throws VideoFrameProcessingException {
    try {
      LogSource source = findLogSource(effects);
      if (source != null) {
        logInput.set(new LogInput(source.appleLogFullRange(), frame));
      }
      switcher.switchToInput(type, frame);
    } finally {
      logInput.remove();
    }
  }

  public static boolean supportsAppleLogYuv() {
    try {
      return GlUtil.getContextMajorVersion() >= 3 && GlUtil.isYuvTargetExtensionSupported();
    } catch (GlUtil.GlException error) {
      return false;
    }
  }

  @Nullable public static GlProgram createLogSampler(boolean external)
      throws VideoFrameProcessingException {
    LogInput source = logInput.get();
    if (source == null) return null;
    try {
      if (!external) return new GlProgram(VERTEX, LOG_RGB_FRAGMENT);
      if (source.fullRange == null || !supportsAppleLogYuv()) {
        return new GlProgram(VERTEX, EXTERNAL_LOG_RGB_FRAGMENT);
      }
      String vertex = "#version 300 es\n" + VERTEX.replace("attribute ", "in ").replace("varying ", "out ");
      GlProgram program = new GlProgram(vertex, LOG_FRAGMENT);
      float ySpan = codePerEightBitStep(source.lumaBitdepth);
      float cSpan = codePerEightBitStep(source.chromaBitdepth);
      program.setFloatsUniform("uRange", source.fullRange
          ? new float[] {0f, 1f, .5f, 1f}
          : new float[] {16f * ySpan, 219f * ySpan, 128f * cSpan, 224f * cSpan});
      return program;
    } catch (GlUtil.GlException error) {
      throw VideoFrameProcessingException.from(error);
    }
  }

  private static float codePerEightBitStep(int depth) {
    int supportedDepth = Math.min(depth, 16);
    return (float) (1 << (supportedDepth - 8)) / ((1 << supportedDepth) - 1);
  }

  private GradeLabHdrPipeline() {}

  /** The clock at the head of a multi-input timeline is independent of the project's color. */
  @Nullable
  public static ColorInfo preferredOutputColor(@Nullable ColorInfo input, VideoCompositorSettings settings) {
    if (settings instanceof Settings) {
      ColorInfo preferred = ((Settings) settings).hdrOutputColor();
      if (preferred != null) return preferred;
    }
    return input;
  }

  public static int linearTransfer() {
    return C.COLOR_TRANSFER_LINEAR;
  }

  public static ColorInfo linearCompositorInput(ColorInfo output) {
    if (!isTransferHdr(output)) return output;
    return output.buildUpon().setColorTransfer(C.COLOR_TRANSFER_LINEAR).setHdrStaticInfo(null).build();
  }

  public static boolean isLinearCompositorInput(ColorInfo input, ColorInfo output) {
    return input.colorSpace == C.COLOR_SPACE_BT2020
        && input.colorTransfer == C.COLOR_TRANSFER_LINEAR
        && output.colorSpace == C.COLOR_SPACE_BT2020;
  }

  public static boolean needsSdrToHdr(ColorInfo input, ColorInfo output) {
    return (input.colorSpace == C.COLOR_SPACE_BT709 || input.colorSpace == C.COLOR_SPACE_BT601)
        && (input.colorTransfer == C.COLOR_TRANSFER_SDR || input.colorTransfer == C.COLOR_TRANSFER_SRGB
            || input.colorTransfer == C.COLOR_TRANSFER_GAMMA_2_2)
        && output.colorSpace == C.COLOR_SPACE_BT2020;
  }

  public static boolean checkAdditionalColorPair(ColorInfo input, ColorInfo output)
      throws VideoFrameProcessingException {
    if (!isTransferHdr(output) || (!isLinearCompositorInput(input, output) && !needsSdrToHdr(input, output))) {
      return false;
    }
    try {
      if (input.isDataSpaceValid() && output.isDataSpaceValid() && GlUtil.getContextMajorVersion() >= 3) {
        return true;
      }
    } catch (GlUtil.GlException error) {
      throw VideoFrameProcessingException.from(error);
    }
    throw new VideoFrameProcessingException("HDR compositing requires a valid color space and OpenGL ES 3.");
  }

  // Invoked only from the instrumented FinalShaderProgramWrapper in the pinned Media3 release.
  @SuppressLint("RestrictedApi")
  public static DefaultShaderProgram createOutputShader(
      Context context, List<GlMatrixTransformation> transformations, List<RgbMatrix> rgbMatrices,
      ColorInfo output, int sdrWorkingColorSpace, @Nullable GlTextureProducer.Listener textureOutput)
      throws VideoFrameProcessingException {
    // Intermediate textures go to the compositor in linear BT.2020. Only the display/encoder
    // surface applies HLG or PQ, after transitions and masks have combined the inputs.
    if (textureOutput != null && isTransferHdr(output)) {
      return DefaultShaderProgram.create(context, transformations, rgbMatrices, true);
    }
    return DefaultShaderProgram.createApplyingOetf(context, transformations, rgbMatrices, output, sdrWorkingColorSpace);
  }

  public static ImmutableList<GlMatrixTransformation> bitmapTransform(int inputType) {
    if (inputType != VideoFrameProcessor.INPUT_TYPE_BITMAP) return ImmutableList.of();
    return ImmutableList.of((MatrixTransformation) timeUs -> {
      Matrix mirror = new Matrix();
      mirror.setScale(1, -1);
      return mirror;
    });
  }

  public static GlProgram createSdrSampler(ColorInfo input, boolean external)
      throws VideoFrameProcessingException {
    String sampler = external
        ? "#extension GL_OES_EGL_image_external : require\nuniform highp samplerExternalOES uTexSampler;\n"
        : "uniform highp sampler2D uTexSampler;\n";
    try {
      GlProgram program = new GlProgram(VERTEX, sampler + FRAGMENT);
      int transfer = input.colorTransfer == C.COLOR_TRANSFER_SRGB ? 1
          : input.colorTransfer == C.COLOR_TRANSFER_GAMMA_2_2 ? 2 : 0;
      program.setIntUniform("uTransfer", transfer);
      return program;
    } catch (GlUtil.GlException error) {
      throw VideoFrameProcessingException.from(error);
    }
  }

  private static final String VERTEX =
      "attribute vec4 aFramePosition;\n"
          + "uniform mat4 uTransformationMatrix, uTexTransformationMatrix;\n"
          + "varying highp vec2 vTexSamplingCoord;\n"
          + "void main() {\n"
          + "  gl_Position = uTransformationMatrix * aFramePosition;\n"
          + "  vec4 uv = vec4(aFramePosition.xy * 0.5 + 0.5, 0.0, 1.0);\n"
          + "  vTexSamplingCoord = (uTexTransformationMatrix * uv).xy;\n"
          + "}\n";

  private static final String FRAGMENT =
      "precision highp float;\n"
          + "varying highp vec2 vTexSamplingCoord;\n"
          + "uniform int uTransfer;\n"
          + "const mat3 TO_2020 = mat3(0.627404, 0.069097, 0.016391,\n"
          + "    0.329283, 0.919540, 0.088013, 0.043314, 0.011362, 0.895595);\n"
          + "vec3 linearize(vec3 rgb) {\n"
          + "  if (uTransfer == 2) return pow(rgb, vec3(2.2));\n"
          + "  if (uTransfer == 1) return mix(rgb / 12.92,\n"
          + "      pow((rgb + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), rgb));\n"
          + "  return mix(rgb / 4.5, pow((rgb + 0.099) / 1.099, vec3(1.0 / 0.45)),\n"
          + "      step(vec3(0.081), rgb));\n"
          + "}\n"
          + "void main() {\n"
          + "  vec4 inputColor = texture2D(uTexSampler, vTexSamplingCoord);\n"
          + "  vec3 straight = inputColor.rgb;\n"
          + "  if (uTransfer == 1 && inputColor.a > 0.0) straight /= inputColor.a;\n"
          + "  gl_FragColor = vec4(0.203 * TO_2020 * linearize(clamp(straight, 0.0, 1.0)), inputColor.a);\n"
          + "}\n";

  private static final String LOG_FRAGMENT =
      "#version 300 es\n"
          + "#extension GL_EXT_YUV_target : require\n"
          + "precision highp float;\n"
          + "uniform __samplerExternal2DY2YEXT uTexSampler;\n"
          + "uniform vec4 uRange;\n"
          + "in highp vec2 vTexSamplingCoord;\n"
          + "out vec4 pixel;\n"
          + "void main() {\n"
          + "  vec3 sampleCode = texture(uTexSampler, vTexSamplingCoord).xyz;\n"
          + "  float y = (sampleCode.x - uRange.x) / uRange.y;\n"
          + "  vec2 chroma = (sampleCode.yz - vec2(uRange.z)) / uRange.w;\n"
          + "  float r = y + 1.4746 * chroma.y;\n"
          + "  float b = y + 1.8814 * chroma.x;\n"
          + "  float g = (y - 0.2627 * r - 0.0593 * b) / 0.678;\n"
          + "  pixel = vec4(r, g, b, 1.0);\n"
          + "}\n";

  private static final String LOG_RGB_FRAGMENT =
      "precision highp float;\n"
          + "uniform sampler2D uTexSampler;\n"
          + "varying highp vec2 vTexSamplingCoord;\n"
          + "void main() { gl_FragColor = texture2D(uTexSampler, vTexSamplingCoord); }\n";

  private static final String EXTERNAL_LOG_RGB_FRAGMENT =
      "#extension GL_OES_EGL_image_external : require\n"
          + "precision highp float;\n"
          + "uniform samplerExternalOES uTexSampler;\n"
          + "varying highp vec2 vTexSamplingCoord;\n"
          + "void main() { gl_FragColor = texture2D(uTexSampler, vTexSamplingCoord); }\n";
}
