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
        if (name == "preReleaseBuild") {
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

// 云知声 AEC（libaec.so）为闭源库，不随仓库分发。默认探测不纳入版本管理的
// third_party_private/voice/jniLibs；也可通过 keystore.properties 的 unisoundJniLibDir
// 或环境变量 CARCLOUD_UNISOUND_AEC_LIB_DIR 指向包含 armeabi-v7a/libaec.so 的目录。
val unisoundJniLibDirRaw = (localProps.getProperty("unisoundJniLibDir")
    ?: System.getenv("CARCLOUD_UNISOUND_AEC_LIB_DIR")
    ?: "third_party_private/voice/jniLibs").trim()
val unisoundJniLibDir = rootProject.file(unisoundJniLibDirRaw).absolutePath
val hasUnisoundAec = File(unisoundJniLibDir, "armeabi-v7a/libaec.so").isFile

val verifyOfflineAsr by tasks.registering {
    val assets = file("src/main/assets/offline")
    val checksums = mapOf(
        "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.zip" to "fe837386269150926091bbc684d4c3787bb6ece14aafb435a06f633cbe63fb92",
        "vosk-model-small-cn-0.22.zip" to "f652529f6c6e75d342b8cd5ed9410071bc160233feb9f0260c04adefc19b5b2d",
    )
    inputs.dir(assets)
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
tasks.named("preBuild") { dependsOn(verifyOfflineAsr) }

android {
    androidResources { noCompress += "zip" }
    namespace = "com.shanoye.voice"
    compileSdk = 34
    ndkVersion = "26.1.10909125"

    defaultConfig {
        applicationId = "com.shanoye.voice"
        minSdk = 26
        targetSdk = 34
        versionCode = 72
        versionName = "1.0.71"
        // 云知声 libaec.so 只提供 32 位 armeabi-v7a；AIKit/Vosk/JNA 的 AAR 都带 v7a，
        // 整套语音 APK 统一出 32 位，避免同一个 APK 里混两个 ABI 触发加载冲突。
        ndk { abiFilters += listOf("armeabi-v7a") }
        buildConfigField("boolean", "HAS_UNISOUND_AEC", hasUnisoundAec.toString())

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
            if (hasUnisoundAec) {
                jniLibs.srcDir(unisoundJniLibDir)
            }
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
