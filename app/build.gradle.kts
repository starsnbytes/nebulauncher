import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val prootNdk = rootProject.file("scripts/fetch-proot.sh").readLines().first { it.startsWith("NDK_VERSION=") }.substringAfter('=')

val sherpaAar = file("libs/sherpa-onnx.aar")

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.reader()?.use(::load)
}

fun releaseSigning(property: String, env: String): String? =
    providers.environmentVariable(env).orNull ?: localProperties.getProperty("release.$property")

val releaseStore = releaseSigning("storeFile", "RELEASE_STORE_FILE")

android {
    namespace = "dev.nebulauncher"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = prootNdk

    defaultConfig {
        applicationId = "dev.nebulauncher"
        minSdk = 29
        targetSdk = 37
        versionCode = 57
        versionName = "1.21.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { buildConfig = true }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    packaging {
        resources.pickFirsts += "META-INF/LICENSE.md"
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so")
        }
    }

    testOptions { unitTests.isReturnDefaultValues = true }

    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = rootProject.file(releaseStore)
                storePassword = releaseSigning("storePassword", "RELEASE_STORE_PASSWORD")
                keyAlias = releaseSigning("keyAlias", "RELEASE_KEY_ALIAS")
                keyPassword = releaseSigning("keyPassword", "RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug { isPseudoLocalesEnabled = true }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-sherpa.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

tasks.withType<Test>().configureEach {
    inputs.dir("src/main/cpp")
    inputs.dir("src/main/assets")
    inputs.dir(rootProject.file("owl/src"))
    inputs.dir(rootProject.file("scripts"))
    inputs.dir(rootProject.file("patches"))
    inputs.files(rootProject.file("build.gradle.kts"), rootProject.file("settings.gradle.kts"), rootProject.file("owl/build.gradle.kts"))
}

tasks.matching { it.name.matches(Regex("pre\\w*ReleaseBuild")) }.configureEach {
    val proot = file("src/main/jniLibs/arm64-v8a/libproot.so")
    doFirst { check(proot.exists()) { "$proot is missing; run scripts/fetch-proot.sh" } }
}

tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val libs = file("src/main/jniLibs/arm64-v8a")
    val root = rootProject.projectDir
    val sources = listOf(rootProject.file("scripts/fetch-proot.sh")) +
        rootProject.fileTree("patches/proot").files.filter { !it.name.startsWith(".") }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
    inputs.files(sources)
    doFirst {
        if (!File(libs, "libproot.so").exists()) return@doFirst
        val digest = MessageDigest.getInstance("SHA-256")
        sources.forEach { digest.update(it.readBytes()) }
        val now = digest.digest().joinToString("") { "%02x".format(it) }
        val built = File(libs, ".source").takeIf { it.isFile }?.readText()?.trim()
        check(built == now) { "$libs was built from an older patches/proot or scripts/fetch-proot.sh; run scripts/fetch-proot.sh" }
        val pinned = sources.first().readLines().first { it.startsWith("PROOT=") }.substringAfter('=')
        val binary = File(libs, "libproot.so").readBytes().toString(Charsets.ISO_8859_1)
        check("\u0000$pinned\u0000" in binary) { "$libs/libproot.so is not proot $pinned; run scripts/fetch-proot.sh" }
    }
}

tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val vt = file("src/main/cpp/ghostty-vt")
    val script = rootProject.file("scripts/fetch-ghostty-vt.sh")
    inputs.file(script)
    doFirst {
        val built = File(vt, ".source").takeIf { it.isFile }?.readText()?.trim() ?: return@doFirst
        val now = MessageDigest.getInstance("SHA-256").digest(script.readBytes()).joinToString("") { "%02x".format(it) }
        check(built == now) { "$vt was built by an older scripts/fetch-ghostty-vt.sh; run it again" }
    }
}

tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val script = rootProject.file("scripts/fetch-sherpa.sh")
    val aar = sherpaAar
    val source = File(aar.path + ".source")
    inputs.file(script)
    doFirst {
        check(aar.isFile) { "$aar is missing; run scripts/fetch-sherpa.sh" }
        val now = MessageDigest.getInstance("SHA-256").digest(script.readBytes()).joinToString("") { "%02x".format(it) }
        check(source.takeIf { it.isFile }?.readText()?.trim() == now) { "$aar was built by an older scripts/fetch-sherpa.sh; run it again" }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose-stability.conf"))
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigationevent)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.commons.compress)
    implementation(libs.androidsvg)
    implementation(libs.zxing.core)
    implementation(libs.bcpg)
    implementation(project(":owl"))
    implementation(files(sherpaAar))
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
