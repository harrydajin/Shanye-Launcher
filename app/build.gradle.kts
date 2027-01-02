import java.text.Normalizer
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

// Compile the existing MIT pronunciation data once. No word segmenter or model is
// loaded on launcher startup. The APK only needs the folded initials and finals.
val soundInput = rootProject.file("voice/src/main/assets/pinyin")
val commandSounds = layout.buildDirectory.dir("generated/command-sounds")
val prepareCommandSounds by tasks.registering {
    val chars = soundInput.resolve("chars.txt")
    val license = soundInput.resolve("LICENSE-pinyin-data.txt")
    inputs.files(chars, license)
    outputs.dir(commandSounds)
    doLast {
        val folder = commandSounds.get().dir("voice").asFile
        folder.mkdirs()
        license.copyTo(folder.resolve(license.name), overwrite = true)
        val groups = sortedMapOf<String, StringBuilder>()
        val nasal = mapOf("ang" to "an", "eng" to "en", "ing" to "in",
            "iang" to "ian", "uang" to "uan", "ueng" to "uen", "ve" to "ue")
        chars.forEachLine(Charsets.UTF_8) { row ->
            if (!row.startsWith("U+")) return@forEachLine
            val code = row.substringAfter("U+").substringBefore(':').toInt(16)
            if (code !in 0x3400..0x9fff && code != 0x3007) return@forEachLine
            val raw = row.substringAfter(':').trim().substringBefore(',').substringBefore(' ')
            val sound = Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replace("u\u0308", "v").filter { it in 'a'..'z' }
            if (sound.isEmpty()) return@forEachLine
            val onset = when {
                sound.startsWith("zh") || sound.startsWith("ch") || sound.startsWith("sh") -> 2
                sound.first() in "aeiouv" -> 0
                else -> 1
            }
            val head = when (val first = sound.take(onset)) {
                "n" -> "l"
                "f" -> "h"
                else -> first.take(1)
            }
            val tail = sound.drop(onset)
            val folded = head + (nasal[tail] ?: tail)
            groups.getOrPut(folded) { StringBuilder() }.append(code.toChar())
        }
        check(groups.values.sumOf { it.length } > 20000)
        folder.resolve("command-sounds.txt").bufferedWriter(Charsets.UTF_8).use { writer ->
            for ((sound, letters) in groups) writer.write("$sound $letters\n")
        }
    }
}

tasks.named("preBuild") { dependsOn(prepareCommandSounds) }

// Reuse the same user-facing release notes in the APK and on the release page.
val releaseAssets = layout.buildDirectory.dir("generated/releaseNotes")
val prepareReleaseNotes by tasks.registering(Sync::class) {
    from(rootProject.file("docs")) {
        include("release-v*.md")
        into("release-notes")
    }
    into(releaseAssets)
}
tasks.named("preBuild") { dependsOn(prepareReleaseNotes) }

// MiSans 可作为应用字体嵌入。源码不分发独立字库，未放置字体文件时仍能构建。
val hasMiSans = file("src/main/res/font/misans_vf.ttf").isFile

android {
    namespace = "com.example.carlauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.carlauncher"
        buildConfigField("int", "MISANS_FONT", if (hasMiSans) "R.font.misans_vf" else "0")
        minSdk = 26          // Android 8.0
        targetSdk = 34
        versionCode = 522
        versionName = "0.7.63"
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
        // Optional release-only assets. Normal builds must never pick up a previous local bundle.
        providers.gradleProperty("desktopRestoreAssets").orNull?.let { path ->
            val root = file(path)
            require(root.resolve("desktop-restore/index.txt").isFile()) { "缺少桌面回退清单" }
            getByName("release").assets.srcDir(root)
        }
        getByName("main") {
            resources.srcDir(commandSounds)
            assets.srcDir(releaseAssets)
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
            "kotlin-tooling-metadata.json"
        )
        // AAR 里的 so 是直接放在 jni/ 下的老格式，关闭压缩、保持对齐
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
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

    // 旧配置把这两个当成普通 dependency 打进 release，纯属白送体积
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")

    // 纯逻辑单元测试（JVM，不依赖真机）
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}




