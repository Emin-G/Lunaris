import java.util.Properties
import javax.inject.Inject
import org.gradle.api.file.FileSystemOperations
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

// Builds each C source into lib<name>.so in nativeLibraryDir, the only app location
// Android lets us exec from (W^X since targetSdk 29): executables, or shared libraries.
abstract class NdkBinaries : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headers: ConfigurableFileCollection

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:Input
    abstract val apiLevel: Property<Int>

    @get:Input
    abstract val shared: Property<Boolean>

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
        val kind = if (shared.get()) {
            listOf("-shared", "-fPIC", "-fvisibility=hidden", "-Wl,-z,defs")
        } else {
            listOf("-fPIE", "-pie")
        }
        val includes = headers.files.map { "-I${it.parentFile.path}" }.distinct()
        sources.forEach { src ->
            execOperations.exec {
                commandLine(
                    listOf(clang.path, "--target=aarch64-linux-android${apiLevel.get()}", "-O2", "-Wall") +
                        kind + includes +
                        listOf("-o", File(abiDir, "lib${src.nameWithoutExtension}.so").path, src.path),
                )
            }
        }
    }
}

// The XKB layout registry winewayland needs, as assets in XKB_CONFIG_ROOT layout (xkb/rules/).
abstract class XkbAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val rules: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(rules)
            into(outputDir.dir("xkb/rules"))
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

    externalNativeBuild {
        cmake {
            path = rootProject.file("components/compositor/CMakeLists.txt")
            version = "4.1.2"
        }
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::titlecase)
        val execHook = tasks.register<NdkBinaries>("build${name}ExecHook") {
            sources.from(rootProject.file("components/exec/lunaris_exec_hook.c"))
            headers.from(rootProject.file("components/exec/lunaris_exec.h"))
            ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
            apiLevel.set(29)
            shared.set(true)
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(execHook, NdkBinaries::outputDir)

        val xkb = tasks.register<XkbAssets>("generate${name}XkbAssets") {
            rules.set(rootProject.layout.projectDirectory.dir("third_party/xkeyboard-config/rules"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(xkb, XkbAssets::outputDir)
    }
    onVariants(selector().withBuildType("debug")) { variant ->
        val name = variant.name.replaceFirstChar(Char::titlecase)
        val spike = tasks.register<NdkBinaries>("build${name}SpikeExecutables") {
            sources.from(fileTree("src/debug/native") { include("*.c") })
            ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
            apiLevel.set(29)
            shared.set(false)
        }
        variant.sources.jniLibs?.apply {
            addGeneratedSourceDirectory(spike, NdkBinaries::outputDir)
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
