import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// These fixed WebView scripts would otherwise be literal source in the DEX.
// The key travels with the app. This is code obfuscation, never a store for secrets.
abstract class PackageLoginScripts : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val scripts: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val base64 = Base64.getEncoder()
        fun seal(file: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            check(cipher.iv.size == 12)
            val data = scripts.file(file).get().asFile.readBytes()
            return base64.encodeToString(cipher.iv + cipher.doFinal(data))
        }

        val target = output.file("com/hongguo/android/LoginScriptData.java").get().asFile
        target.parentFile.mkdirs()
        target.writeText("""
            package com.hongguo.android;
            final class LoginScriptData {
                static final String KEY = "${base64.encodeToString(key.encoded)}";
                static final String VIEWPORT = "${seal("desktop-viewport.js")}";
                static final String OPEN = "${seal("open-dialog.js")}";
                static final String VISIBLE = "${seal("dialog-visible.js")}";
            }
        """.trimIndent())
    }
}

androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar { it.uppercase() }
    val task = tasks.register<PackageLoginScripts>("package${name}LoginScripts") {
        scripts.set(layout.projectDirectory.dir("src/main/web"))
    }
    variant.sources.java!!.addGeneratedSourceDirectory(task, PackageLoginScripts::output)
}

// Every release uses the same encrypted PKCS#12 file, including builds on a new machine.
val releaseKey = rootProject.file("signing/hongguo-mobile.p12")
val releaseAlias = "hongguo-mobile"
val passwordFile = File(System.getProperty("user.home"), ".android/guo-duanju-mobile/release.password")
val releasePassword = providers.environmentVariable("HONGGUO_SIGNING_PASSWORD")
    .orElse(providers.fileContents(layout.projectDirectory.file(passwordFile.absolutePath)).asText)
    .map { it.trim() }.orNull

// Check the identity at execution time so a missing password never blocks debug builds.
val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
    val keyFile = releaseKey
    val alias = releaseAlias
    val password = releasePassword
    val pin = rootProject.file("signing/release.sha256")
    val injected = providers.gradleProperty("android.injected.signing.store.file").isPresent
    doLast {
        check(!injected) { "请使用 assembleRelease 构建，不要在 Android Studio 中另选签名密钥。" }
        check(!password.isNullOrBlank()) {
            "缺少正式签名密码。请使用 GitHub Actions，或按 docs/releasing.md 配置本机密码。"
        }
        check(keyFile.isFile) { "缺少签名文件，请从仓库恢复 signing/hongguo-mobile.p12。" }
        val store = KeyStore.getInstance("PKCS12")
        try {
            keyFile.inputStream().use { store.load(it, password.toCharArray()) }
        } catch (_: java.io.IOException) {
            throw GradleException("签名密码错误或密钥文件已损坏，已停止构建。")
        }
        check(store.isKeyEntry(alias)) { "密钥库缺少正式签名条目。" }
        val digest = MessageDigest.getInstance("SHA-256").digest(store.getCertificate(alias).encoded)
        check(HexFormat.of().formatHex(digest) == pin.readText().trim()) {
            "签名证书与仓库记录的 SHA-256 不一致，已停止构建。"
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" || it.name == "validateSigningRelease" }.configureEach {
    dependsOn(verifyReleaseSigning)
}

android {
    namespace = "com.kadaliao.kaixinguo"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.guo.duanjumobile"
        // Android 9: the first that decodes the CDN's HEIC covers.
        minSdk = 28
        targetSdk = 36
        versionCode = 18
        versionName = "1.1.16"
    }

    signingConfigs {
        create("release") {
            storeFile = releaseKey
            storeType = "PKCS12"
            storePassword = releasePassword
            keyAlias = releaseAlias
            keyPassword = releasePassword
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // One installable APK for phones and tablets.
    defaultConfig { ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64") } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    lint {
        // Media3 marks much of what an app needs (its data sources, the
        // player view's settings) as unstable API; an app, unlike a library,
        // may use it.
        disable += "UnsafeOptInUsageError"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // The fork's aar comes without a POM, so its one dependency is listed here.
    implementation(files("libs/openhongguo-0.4.1-kx.4.aar"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.coroutines.test)
}
