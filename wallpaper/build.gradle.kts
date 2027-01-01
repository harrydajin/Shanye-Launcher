import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 与主工程共用项目根目录的 keystore.properties（可选）：
// 缺少完整配置时 release 默认失败，仅 -PallowDebugReleaseSigning=true 时回退 debug 签名。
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
    namespace = "com.example.carwallpaper"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.carwallpaper"
        minSdk = 26
        targetSdk = 34
        versionCode = 89
        versionName = "0.2.89"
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
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // 与桌面共用同一份编译期配置源码（昼夜过渡时长等）。
    sourceSets {
        getByName("main") {
            java.srcDir("$rootDir/shared/src/main/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs.excludes += "**/libscenejni.so"
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES"
        )
    }
}

dependencies {
    implementation(project(":scene-engine"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
