package com.aftab.build;

import com.android.build.api.instrumentation.AsmClassVisitorFactory;
import com.android.build.api.instrumentation.ClassContext;
import com.android.build.api.instrumentation.ClassData;
import com.android.build.api.instrumentation.InstrumentationParameters;
import java.util.Set;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Adapts the pinned Media3 graph into an HDR compositor without replacing its frame scheduler. */
public abstract class Media3HdrCompositor
    implements AsmClassVisitorFactory<InstrumentationParameters.None> {
  private static final String COMMON = "androidx/media3/common/";
  private static final String EFFECT = "androidx/media3/effect/";
  private static final String COLOR = "L" + COMMON + "ColorInfo;";
  private static final String FORMAT = "L" + COMMON + "Format;";
  private static final String CODEC_DESCRIPTION = COMMON + "util/CodecSpecificDataUtil";
  private static final String SETTINGS = "L" + COMMON + "VideoCompositorSettings;";
  private static final String BRIDGE = EFFECT + "GradeLabHdrPipeline";
  private static final String VFP = EFFECT + "DefaultVideoFrameProcessor";
  private static final String COMPOSITOR = EFFECT + "DefaultVideoCompositor";
  private static final String GRAPH = EFFECT + "MultipleInputVideoGraph";
  private static final String FINAL_SHADER = EFFECT + "FinalShaderProgramWrapper";
  private static final String SHADER = EFFECT + "DefaultShaderProgram";
  private static final String EXPORTER = "androidx/media3/transformer/VideoSampleExporter";
  private static final String SAMPLE_EXPORTER = "androidx/media3/transformer/SampleExporter";
  private static final String TRANSFORMER_UTIL = "androidx/media3/transformer/TransformerUtil";
  private static final String PRORES = "video/prores";
  private static final String PLAYBACK = "androidx/media3/exoplayer/video/PlaybackVideoGraphWrapper";
  private static final String POOL = EFFECT + "TexturePool";
  private static final String INPUT_SWITCHER = EFFECT + "InputSwitcher";
  private static final String INPUT_STREAM = VFP + "$InputStreamInfo";
  private static final String CONTEXT = "Landroid/content/Context;";
  private static final String PROGRAM = "L" + COMMON + "util/GlProgram;";
  private static final String SHADER_TYPE = "L" + SHADER + ";";
  private static final String LIST = "Ljava/util/List;";
  private static final String LISTS = LIST + LIST;
  private static final String IMMUTABLE_LIST = "Lcom/google/common/collect/ImmutableList;";
  private static final String COMPOSITOR_POOL = "outputTexturePool";
  private static final Set<String> CLASSES =
      Set.of(VFP, COMPOSITOR, GRAPH, FINAL_SHADER, SHADER, EXPORTER, SAMPLE_EXPORTER, TRANSFORMER_UTIL, PLAYBACK, CODEC_DESCRIPTION);

  @Override
  public boolean isInstrumentable(ClassData data) {
    return CLASSES.contains(data.getClassName().replace('.', '/'));
  }

  @Override
  public ClassVisitor createClassVisitor(ClassContext context, ClassVisitor next) {
    String owner = context.getCurrentClassData().getClassName().replace('.', '/');
    return new ClassVisitor(Opcodes.ASM9, next) {
      @Override
      public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
        if (owner.equals(COMPOSITOR) && name.equals(COMPOSITOR_POOL)) {
          // The texture pool switches precision before the first frame is queued.
          access &= ~Opcodes.ACC_FINAL;
        }
        return super.visitField(access, name, descriptor, signature, value);
      }

      @Override
      public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        MethodVisitor nextMethod = super.visitMethod(access, name, descriptor, signature, exceptions);
        if (nextMethod == null) return null;
        int expected = expectedEdits(owner, name, descriptor);
        if (expected == 0) return nextMethod;
        return new MethodVisitor(Opcodes.ASM9, nextMethod) {
          private int edits;

          @Override
          public void visitCode() {
            super.visitCode();
            if (owner.equals(SAMPLE_EXPORTER) || owner.equals(TRANSFORMER_UTIL)) {
              // The software ProRes writer provides both the codec and the MOV muxer.
              // Media3's ordinary check only looks for platform MediaCodec encoders.
              Label platform = new Label();
              mv.visitLdcInsn(PRORES);
              if (owner.equals(SAMPLE_EXPORTER)) {
                var(0);
                mv.visitFieldInsn(Opcodes.GETFIELD, COMMON + "Format", "sampleMimeType", "Ljava/lang/String;");
              } else {
                var(1);
              }
              mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false);
              mv.visitJumpInsn(Opcodes.IFEQ, platform);
              if (owner.equals(SAMPLE_EXPORTER)) {
                var(1);
                mv.visitLdcInsn(PRORES);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "contains", "(Ljava/lang/Object;)Z", true);
                mv.visitJumpInsn(Opcodes.IFEQ, platform);
                mv.visitLdcInsn(PRORES);
              } else {
                var(1);
                mv.visitVarInsn(Opcodes.ILOAD, 0);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "android/util/Pair", "create",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Landroid/util/Pair;", false);
              }
              mv.visitInsn(Opcodes.ARETURN);
              mv.visitLabel(platform);
              edits++;
            } else if (owner.equals(CODEC_DESCRIPTION)) {
              var(0);
              bridge("withVp9Profile", "(" + FORMAT + ")" + FORMAT);
              mv.visitVarInsn(Opcodes.ASTORE, 0);
              edits++;
            } else if (owner.equals(VFP) && name.equals("checkColors")) {
              Label stock = new Label();
              var(0);
              var(1);
              bridge("checkAdditionalColorPair", "(" + COLOR + COLOR + ")Z");
              mv.visitJumpInsn(Opcodes.IFEQ, stock);
              mv.visitInsn(Opcodes.RETURN);
              mv.visitLabel(stock);
              edits++;
            } else if (owner.equals(SHADER) && name.equals("setGainmap")) {
              Label gainmap = new Label();
              var(0);
              mv.visitFieldInsn(Opcodes.GETFIELD, SHADER, "glProgram", PROGRAM);
              mv.visitLdcInsn("uGainmapTexSampler");
              mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, COMMON + "util/GlProgram", "getUniformLocation", "(Ljava/lang/String;)I", false);
              mv.visitJumpInsn(Opcodes.IFGE, gainmap);
              mv.visitInsn(Opcodes.RETURN);
              mv.visitLabel(gainmap);
              edits++;
            } else if (owner.equals(SHADER)) {
              boolean external = name.equals("createWithExternalSampler");
              Label stock = new Label();
              Label noLog = new Label();
              mv.visitInsn(external ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
              bridge("createLogSampler", "(Z)" + PROGRAM);
              mv.visitInsn(Opcodes.DUP);
              mv.visitJumpInsn(Opcodes.IFNULL, noLog);
              mv.visitVarInsn(Opcodes.ASTORE, 5);
              mv.visitTypeInsn(Opcodes.NEW, SHADER);
              mv.visitInsn(Opcodes.DUP);
              mv.visitVarInsn(Opcodes.ALOAD, 5);
              if (external) {
                mv.visitInsn(Opcodes.DUP);
                mv.visitVarInsn(Opcodes.ILOAD, 4);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, COMMON + "util/GlProgram",
                    "setExternalTexturesRequireNearestSampling", "(Z)V", false);
                emptyList();
              } else {
                mv.visitVarInsn(Opcodes.ILOAD, 4);
                bridge("bitmapTransform", "(I)" + IMMUTABLE_LIST);
              }
              emptyList();
              bridge("linearTransfer", "()I");
              mv.visitInsn(Opcodes.ICONST_1);
              mv.visitMethodInsn(Opcodes.INVOKESPECIAL, SHADER, "<init>",
                  "(" + PROGRAM + IMMUTABLE_LIST + IMMUTABLE_LIST + "IZ)V", false);
              mv.visitInsn(Opcodes.ARETURN);
              mv.visitLabel(noLog);
              mv.visitInsn(Opcodes.POP);
              if (!external) {
                Label sdr = new Label();
                var(1);
                var(2);
                bridge("isLinearCompositorInput", "(" + COLOR + COLOR + ")Z");
                mv.visitJumpInsn(Opcodes.IFEQ, sdr);
                var(0);
                emptyList();
                emptyList();
                mv.visitInsn(Opcodes.ICONST_1);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, SHADER, "create",
                    "(" + CONTEXT + LISTS + "Z)" + SHADER_TYPE, false);
                mv.visitInsn(Opcodes.ARETURN);
                mv.visitLabel(sdr);
              }
              var(1);
              var(2);
              bridge("needsSdrToHdr", "(" + COLOR + COLOR + ")Z");
              mv.visitJumpInsn(Opcodes.IFEQ, stock);
              mv.visitTypeInsn(Opcodes.NEW, SHADER);
              mv.visitInsn(Opcodes.DUP);
              var(1);
              mv.visitInsn(external ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
              bridge("createSdrSampler", "(" + COLOR + "Z)" + PROGRAM);
              if (external) {
                mv.visitInsn(Opcodes.DUP);
                mv.visitVarInsn(Opcodes.ILOAD, 4);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, COMMON + "util/GlProgram",
                    "setExternalTexturesRequireNearestSampling", "(Z)V", false);
                emptyList();
              } else {
                mv.visitVarInsn(Opcodes.ILOAD, 4);
                bridge("bitmapTransform", "(I)" + IMMUTABLE_LIST);
              }
              emptyList();
              bridge("linearTransfer", "()I");
              mv.visitInsn(Opcodes.ICONST_1);
              mv.visitMethodInsn(Opcodes.INVOKESPECIAL, SHADER, "<init>",
                  "(" + PROGRAM + IMMUTABLE_LIST + IMMUTABLE_LIST + "IZ)V", false);
              mv.visitInsn(Opcodes.ARETURN);
              mv.visitLabel(stock);
              edits++;
            }
          }

          @Override
          public void visitFieldInsn(int opcode, String fieldOwner, String field, String desc) {
            if (owner.equals(COMPOSITOR) && opcode == Opcodes.PUTFIELD && field.equals("configuredColorInfo")) {
              super.visitFieldInsn(opcode, fieldOwner, field, desc);
              Label sdr = new Label();
              var(4);
              mv.visitMethodInsn(Opcodes.INVOKESTATIC, COMMON + "ColorInfo", "isTransferHdr", "(" + COLOR + ")Z", false);
              mv.visitJumpInsn(Opcodes.IFEQ, sdr);
              var(0);
              mv.visitTypeInsn(Opcodes.NEW, POOL);
              mv.visitInsn(Opcodes.DUP);
              mv.visitInsn(Opcodes.ICONST_1);
              var(0);
              mv.visitFieldInsn(Opcodes.GETFIELD, COMPOSITOR, COMPOSITOR_POOL, "L" + POOL + ";");
              mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, POOL, "capacity", "()I", false);
              mv.visitMethodInsn(Opcodes.INVOKESPECIAL, POOL, "<init>", "(ZI)V", false);
              mv.visitFieldInsn(Opcodes.PUTFIELD, COMPOSITOR, COMPOSITOR_POOL, "L" + POOL + ";");
              mv.visitLabel(sdr);
              edits++;
              return;
            }
            super.visitFieldInsn(opcode, fieldOwner, field, desc);
            if (owner.equals(EXPORTER) && opcode == Opcodes.GETFIELD && fieldOwner.equals(COMMON + "Format")
                && field.equals("colorInfo")) {
              var(4);
              bridge("preferredOutputColor", "(" + COLOR + SETTINGS + ")" + COLOR);
              edits++;
            } else if (owner.equals(GRAPH) && opcode == Opcodes.GETFIELD && field.equals("outputColorInfo")) {
              bridge("linearCompositorInput", "(" + COLOR + ")" + COLOR);
              edits++;
            }
          }

          @Override
          public void visitMethodInsn(int opcode, String methodOwner, String method, String desc, boolean itf) {
            if (owner.equals(VFP) && name.equals("configure") && methodOwner.equals(VFP)
                && method.equals("checkColors")) {
              mv.visitInsn(Opcodes.SWAP);
              var(1);
              mv.visitFieldInsn(Opcodes.GETFIELD, INPUT_STREAM, "effects", LIST);
              bridge("logValidationInputColor", "(" + COLOR + LIST + ")" + COLOR);
              mv.visitInsn(Opcodes.SWAP);
              edits++;
            }
            if (owner.equals(VFP) && name.equals("configure") && methodOwner.equals(INPUT_SWITCHER)
                && method.equals("switchToInput")) {
              var(1);
              mv.visitFieldInsn(Opcodes.GETFIELD, INPUT_STREAM, "effects", LIST);
              bridge("switchInput", "(L" + INPUT_SWITCHER + ";IL" + COMMON + "FrameInfo;" + LIST + ")V");
              edits++;
              return;
            }
            if ((owner.equals(VFP) && name.equals("queueInputBitmap") || owner.equals(COMPOSITOR))
                && methodOwner.equals(COMMON + "ColorInfo") && method.equals("isTransferHdr")) {
              // Permit SDR bitmap clocks/gaps and let the sampler linearize them. In the
              // compositor, texture precision is chosen from the first input instead.
              mv.visitInsn(Opcodes.POP);
              mv.visitInsn(Opcodes.ICONST_0);
              edits++;
              return;
            }
            if (owner.equals(FINAL_SHADER) && methodOwner.equals(SHADER) && method.equals("createApplyingOetf")) {
              var(0);
              String listener = "L" + EFFECT + "GlTextureProducer$Listener;";
              mv.visitFieldInsn(Opcodes.GETFIELD, FINAL_SHADER, "textureOutputListener", listener);
              bridge("createOutputShader", "(" + CONTEXT + LISTS + COLOR + "I" + listener + ")" + SHADER_TYPE);
              edits++;
              return;
            }
            super.visitMethodInsn(opcode, methodOwner, method, desc, itf);
            if (owner.equals(PLAYBACK) && method.equals("getAdjustedInputColorInfo")) {
              var(0);
              mv.visitFieldInsn(Opcodes.GETFIELD, PLAYBACK, "compositorSettings", SETTINGS);
              bridge("preferredOutputColor", "(" + COLOR + SETTINGS + ")" + COLOR);
              edits++;
            }
          }

          @Override
          public void visitEnd() {
            if (edits != expected) {
              throw new IllegalStateException("Review the GradeLab HDR integration for " + owner + "." + name
                  + " (expected " + expected + " Media3 instructions, found " + edits + ")");
            }
            super.visitEnd();
          }

          private void var(int index) {
            mv.visitVarInsn(Opcodes.ALOAD, index);
          }

          private void bridge(String method, String desc) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, BRIDGE, method, desc, false);
          }

          private void emptyList() {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "com/google/common/collect/ImmutableList",
                "of", "()" + IMMUTABLE_LIST, false);
          }
        };
      }
    };
  }

  private static int expectedEdits(String owner, String method, String descriptor) {
    if ((owner.equals(SAMPLE_EXPORTER) && method.equals("findSupportedMimeTypeForEncoderAndMuxer"))
        || (owner.equals(TRANSFORMER_UTIL) && method.equals("getOutputMimeTypeAndHdrModeAfterFallback"))) return 1;
    if (owner.equals(CODEC_DESCRIPTION) && method.equals("getMediaCodecProfileAndLevel")
        && descriptor.startsWith("(" + FORMAT + ")")) return 1;
    if (owner.equals(COMPOSITOR) && method.equals("queueInputTexture")) return 2;
    if (owner.equals(VFP) && (method.equals("checkColors") || method.equals("queueInputBitmap"))) return 1;
    if (owner.equals(VFP) && method.equals("configure") && descriptor.equals("(L" + INPUT_STREAM + ";Z)V")) return 2;
    if (owner.equals(GRAPH) && method.equals("queueCompositionOutputInternal")) return 1;
    if (owner.equals(FINAL_SHADER) && method.equals("createDefaultShaderProgram")) return 1;
    if (owner.equals(SHADER) && (method.equals("createWithExternalSampler") || method.equals("createWithInternalSampler") || method.equals("setGainmap"))) return 1;
    if (owner.equals(PLAYBACK) && method.equals("registerInput") && descriptor.equals("(L" + COMMON + "Format;I)Z")) return 1;
    if (owner.equals(EXPORTER) && method.equals("<init>")) return 1;
    return 0;
  }
}
