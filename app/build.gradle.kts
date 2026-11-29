import java.util.Properties
import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun local(key: String, default: String = ""): String = localProperties.getProperty(key, default)

// Builds standalone executables named lib<name>.so so they land in nativeLibraryDir,
// the only app location Android lets us exec from (W^X since targetSdk 29).
abstract class NdkExecutables : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:Input
    abstract val apiLevel: Property<Int>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun build() {
        val os = System.getProperty("os.name").lowercase()
        val host = when {
            os.startsWith("windows") -> "windows-x86_64"
            os.startsWith("mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        val exe = if (os.startsWith("windows")) ".exe" else ""
        val clang = ndkDirectory.get().file("toolchains/llvm/prebuilt/$host/bin/clang$exe").asFile
        val abiDir = outputDir.get().dir("arm64-v8a").asFile.apply {
            deleteRecursively()
            mkdirs()
        }
        sources.forEach { src ->
            execOperations.exec {
                commandLine(
                    clang.path, "--target=aarch64-linux-android${apiLevel.get()}",
                    "-O2", "-fPIE", "-pie",
                    "-o", File(abiDir, "lib${src.nameWithoutExtension}.so").path,
                    src.path,
                )
            }
        }
    }
}

android {
    namespace = "studio.arite.lunaris"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "studio.arite.lunaris"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "BRIDGE_TOKEN", "\"${local("lunaris.bridge.token")}\"")
            buildConfigField("String", "BRIDGE_ALLOW", "\"${local("lunaris.bridge.allow")}\"")
            buildConfigField("int", "BRIDGE_PORT", local("lunaris.bridge.port", "7272"))
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        val task = tasks.register<NdkExecutables>("build${variant.name.replaceFirstChar(Char::titlecase)}SpikeExecutables") {
            sources.from(fileTree("src/debug/native") { include("*.c") })
            ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
            apiLevel.set(29)
        }
        variant.sources.jniLibs?.apply {
            addGeneratedSourceDirectory(task, NdkExecutables::outputDir)
            addStaticSourceDirectory("spike-libs")
        }
    }
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
