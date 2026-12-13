import java.util.Base64
import java.util.Properties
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
                static final String PHONE = "${seal("phone-viewport.js")}";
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

// Release signing comes from keystore.properties, which stays out of git;
// without it, release builds are signed with the debug key.
val keystore = Properties().apply {
    val localKey = File(System.getProperty("user.home"), ".android/guo-duanju-mobile/keystore.properties")
    (rootProject.file("keystore.properties").takeIf { it.exists() } ?: localKey).takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.kadaliao.kaixinguo"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.guo.duanjumobile"
        // Android 9: the first that decodes the CDN's HEIC covers.
        minSdk = 28
        targetSdk = 36
        versionCode = 10
        versionName = "1.1.8"
    }

    signingConfigs {
        if (keystore.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
