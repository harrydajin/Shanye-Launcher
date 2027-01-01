import java.security.MessageDigest
import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 与主工程共用项目根目录的 keystore.properties（可选）：
// release 构建缺少完整配置时默认失败，仅 -PallowDebugReleaseSigning=true 时回退 debug 签名。
val localProps = Properties().apply {
    val f = rootProject.file(System.getenv("CARCC_SIGNING_PROPERTIES") ?: "keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseStoreFile = localProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = releaseStoreFile != null && localProps.getProperty("storePassword") != null &&
    localProps.getProperty("keyAlias") != null && localProps.getProperty("keyPassword") != null
val allowDebugReleaseSigning = findProperty("allowDebugReleaseSigning")?.toString()
    ?.equals("true", ignoreCase = true) == true
if (!hasReleaseSigning && !allowDebugReleaseSigning) {
    tasks.configureEach {
        if (name == "preReleaseBuild" || name == "preAppOnlyBuild") {
            doFirst {
                throw GradleException(
                    "发布构建缺少正式签名：CarLauncher 根目录未配置完整的 keystore.properties。" +
                        "请参考 keystore.properties.example 配置正式证书；" +
                        "仅本地自用更新 debug 签名安装包时，显式追加 -PallowDebugReleaseSigning=true 再构建。"
                )
            }
        }
    }
}
// 账号通过用户名密码/扫码登录；构建期不再注入任何内置账号凭证，ASR 使用桌面共享的登录会话。

// Optional AEC extensions are installed separately. Never merge private JNI directories.

val verifyOfflineAsr by tasks.registering {
    val assets = file("src/main/assets/offline")
    val checksums = mapOf(
        "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.zip" to "fe837386269150926091bbc684d4c3787bb6ece14aafb435a06f633cbe63fb92",
    )
    inputs.files(checksums.keys.map { assets.resolve(it) })
    inputs.property("asrChecksums", checksums)
    doLast {
        checksums.forEach { (name, expected) ->
            val model = assets.resolve(name)
            check(model.isFile) { "Missing $name. See README for offline voice build steps." }
            val digest = MessageDigest.getInstance("SHA-256")
            model.inputStream().use { input ->
                val block = ByteArray(128 * 1024)
                while (true) {
                    val n = input.read(block)
                    if (n < 0) break
                    digest.update(block, 0, n)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == expected) {
                "Offline model checksum mismatch: $name"
            }
        }
    }
}
// 旧工作区可能仍有 Vosk ZIP。只将指定的主模型复制到首次安装包。
val commonVoiceAssets by tasks.registering(Sync::class) {
    from("src/main/assets") { exclude("offline/*.zip") }
    into(layout.buildDirectory.dir("generated/voice/common"))
}
val offlineVoiceAssets by tasks.registering(Sync::class) {
    dependsOn(verifyOfflineAsr)
    from("src/main/assets") { include("offline/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.zip") }
    into(layout.buildDirectory.dir("generated/voice/primary"))
}
tasks.named("preBuild") { dependsOn(commonVoiceAssets) }
tasks.matching { it.name == "preDebugBuild" || it.name == "preReleaseBuild" }.configureEach {
    dependsOn(offlineVoiceAssets)
}

android {
    androidResources { noCompress += "zip" }
    namespace = "com.shanoye.voice"
    compileSdk = 34
    ndkVersion = "26.1.10909125"

    // Independent, directly installable APKs. Keep the same versionCode so a
    // device can update from the universal package without changing channels.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    defaultConfig {
        applicationId = "com.shanoye.voice"
        minSdk = 26
        targetSdk = 34
        versionCode = 79
        versionName = "1.0.78"

        externalNativeBuild {
            cmake {
                // SpeexDSP 只用浮点 + kissfft，不开 NEON 汇编，省得踩 ABI 差异
                arguments += listOf("-DANDROID_STL=c++_static")
                cFlags += listOf("-O2", "-ffast-math")
            }
        }

    }

    buildFeatures {
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            java.srcDir("$rootDir/shared/src/main/java")
            assets.setSrcDirs(listOf(layout.buildDirectory.dir("generated/voice/common")))
        }
        listOf("debug", "release").forEach {
            getByName(it).assets.srcDir(layout.buildDirectory.dir("generated/voice/primary"))
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = localProps.getProperty("storePassword")
                keyAlias = localProps.getProperty("keyAlias")
                keyPassword = localProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("appOnly") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
            "kotlin-tooling-metadata.json"
        )
        // The JNA AAR includes retired ABIs which lack speech libraries.
        jniLibs.excludes += setOf("**/armeabi/**", "**/mips/**", "**/mips64/**", "**/libaec.so")
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")

    // 离线识别引擎，随语音 APK 一起走
    implementation(files("libs/vosk-android-0.3.47.aar"))
    implementation(files("libs/jna-5.13.0.aar"))


}
