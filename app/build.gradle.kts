plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mask.subtitle"
    compileSdk = 35
    // 与 .toolchain 中安装的构建工具完全一致，避免联网下载
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.mask.subtitle"
        minSdk = 26          // Android 8.0 起 TYPE_APPLICATION_OVERLAY 可用
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
    }

    buildTypes {
        release {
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
}

// 零第三方依赖：只用 android.* 框架 API，构建完全离线
dependencies {
}
