import com.aftab.build.Media3HdrCompositor
import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationScope
import org.gradle.api.file.DirectoryProperty
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
}

abstract class BuildProResTask : DefaultTask() {
    @get:InputDirectory
    abstract val nativeSources: DirectoryProperty

    @get:Internal
    abstract val sdk: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:LocalState
    abstract val sourceDownloads: DirectoryProperty

    @get:OutputDirectory
    abstract val libraries: DirectoryProperty

    @get:OutputDirectory
    abstract val notices: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun generate() {
        exec.exec {
            commandLine(
                "bash",
                nativeSources.file("build-android.sh").get().asFile.absolutePath,
                sdk.dir("ndk/${ndkVersion.get()}").get().asFile.absolutePath,
                sourceDownloads.get().asFile.absolutePath,
                libraries.get().asFile.absolutePath,
                notices.get().asFile.absolutePath,
            )
        }
    }
}

val nativeNdkVersion = "28.2.13676358"

android {
    namespace = "com.aftab.gradelab"
    compileSdk {
        version = release(37)
    }
    ndkVersion = nativeNdkVersion

    defaultConfig {
        applicationId = "com.video.edit.color.grading.gradelab"
        minSdk = 33
        targetSdk = 36
        versionCode = 14
        versionName = "1.1.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    androidResources {
        noCompress += listOf("m4a", "xz")
    }
    buildFeatures {
        compose = true
    }
}

val buildProRes = tasks.register<BuildProResTask>("buildProRes") {
    nativeSources.set(layout.projectDirectory.dir("src/main/cpp/prores"))
    sdk.set(androidComponents.sdkComponents.sdkDirectory)
    ndkVersion.set(nativeNdkVersion)
    sourceDownloads.set(layout.buildDirectory.dir("prores-download"))
    libraries.set(layout.buildDirectory.dir("generated/prores/jniLibs"))
    notices.set(layout.buildDirectory.dir("generated/prores/assets"))
}

// The pinned Media3 graph needs 16-bit float compositing for layered HDR preview and export.
check(libs.versions.media3.get() == "1.11.1") { "Review the HDR compositor before upgrading Media3." }
androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildProRes, BuildProResTask::libraries)
        variant.sources.assets?.addGeneratedSourceDirectory(buildProRes, BuildProResTask::notices)
        variant.instrumentation.transformClassesWith(
            Media3HdrCompositor::class.java,
            InstrumentationScope.ALL,
        ) {}
        variant.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COMPUTE_FRAMES_FOR_INSTRUMENTED_METHODS)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.effect)
    implementation(libs.media3.transformer)
    implementation(libs.androidx.heifwriter)
    implementation(libs.androidx.exifinterface)
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation(libs.media3.ui)
    implementation(libs.play.billing)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
