import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 正式发行签名读取 CARCC_SIGNING_PROPERTIES 或本地 keystore.properties：
//   storeFile=keystore/release.jks
//   storePassword=...
//   keyAlias=...
//   keyPassword=...
// 仅当显式传入 -PallowDebugReleaseSigning=true 时才回退 debug 签名用于本地自用构建。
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
// 账号通过用户名密码/扫码登录；构建期不再注入任何内置账号凭证。

android {
    namespace = "com.example.carlauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.carlauncher"
        minSdk = 26          // 7862 / Android 10 起步
        targetSdk = 34
        versionCode = 499
        versionName = "0.7.43"
        // 只留 arm64：车机是 aarch64，Vosk 四个架构的 so 全带上多出 26MB，
        // 砍掉 armeabi-v7a/x86/x86_64 后 APK 少一大半
        ndk { abiFilters += listOf("arm64-v8a") }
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
            // R8：吊打"10MB 包、23000 个类"的根源。之前一直关着，
            // material-icons-extended 那五千个图标类原样躺在 dex 里。
            isMinifyEnabled = true
            // 顺手删掉未被引用的资源
            isShrinkResources = true
            // 配置了正式 keystore 就用正式签名；缺少配置时 release 已由 preReleaseBuild 拦截，
            // 只有显式传入 -PallowDebugReleaseSigning=true 才会走到这里的 debug 签名回退。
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

    // 桌面与壁纸共用的编译期配置源码（昼夜过渡时长等），两个 APK 编译同一份文件。
    sourceSets {
        getByName("main") {
            java.srcDir("$rootDir/shared/src/main/java")
            java.srcDir("$rootDir/shared-ui/src/main/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // Compose 强跳过：参数"值相等但实例不同"的 Composable 不再重组。
        // 车机上最直观的收益是切页、滑动时掉帧变少。
        freeCompilerArgs += listOf(
            "-P", "plugin:androidx.compose.compiler.plugins.kotlin:experimentalStrongSkipping=true"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.8" }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
            // HanLP portable 把整套词典塞进了 jar 资源（解压 22MB、压缩后 6.5MB），
            // 我们只调 HanLP.segment 做分词 + 词性判断，用到的只有核心词表、
            // ngram、CustomDictionary、CharTable 和词性表。下面这些是拼音转换、
            // 人名/机构名/地名识别、繁简转换、同义词各自专用的表，删掉不影响分词。
            //
            // 注意 person 那套不能删：ViterbiSegment 的静态初始化里硬加载人名词典
            // （PersonDictionary.<clinit>），缺文件直接抛"人名词典加载失败"，
            // 整个分词都不可用，试过了。所以这里只去掉另外五类。
            // 拼音表必须留：voice 的 VoiceFuzzy 靠它把"你好小字/你好小智"折成同一串音节。
            // 只留 463KB 的 pinyin.txt，不带 2.7MB 的 .bin 预编译缓存（首次读 txt 会慢几百毫秒，
            // 由 VoiceFuzzy 在后台预热线程里提前踩掉）。
            "data/dictionary/pinyin/pinyin.txt.bin",
            "data/dictionary/tc/**",
            "data/dictionary/synonym/**",
            "data/dictionary/organization/**",
            "data/dictionary/place/**"
        )
        // AAR 里的 so 是直接放在 jni/ 下的老格式，关闭压缩、保持对齐
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    // 安装后把 baseline profile 编译成机器码，冷启动少走一遍 JIT
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")

    // 文字层 NLU：把"导航到晋城"切成动作词+地名名词短语，离线便携词典版。
    // 收音和 Vosk 识别已拆到独立语音 APK，桌面只做文字理解。
    implementation("com.hankcs:hanlp:portable-1.8.3")

    // 旧配置把这两个当成普通 dependency 打进 release，纯属白送体积
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")

    // 纯逻辑单元测试（JVM，不依赖真机）
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}




