import java.util.Properties

plugins {
    id("com.android.application")
    // AGP 9 起内置 Kotlin 支持，不需要再应用 kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 正式签名配置放在工程根目录的 signing.properties（不入库），内容：
// storeFile / storePassword / keyAlias / keyPassword。
// 没有这个文件时 release 仍可构建，但产物是未签名包（供开源构建者使用）。
val signingPropsFile = rootProject.file("signing.properties")
val signingProps = Properties().apply {
    if (signingPropsFile.isFile) {
        signingPropsFile.inputStream().use { load(it) }
    }
}
val hasReleaseSigning = signingPropsFile.isFile &&
    !signingProps.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.livebridge.hdr"
    compileSdk = 37
    // Compose 1.13.x 要求编译到 37.1 及以上的平台
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.livebridge.hdr"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "2.1"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
                // minSdk 29，不需要 v1；v2 + v3。v3.1 只在密钥轮转时才有意义，v4 只是 adb 增量安装用。
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // 只用于在真机上采集 Baseline Profile：正式签名、不可调试、不跑 R8，
        // 这样 ART 记录到的是原始类名，AGP 在构建 release 时会用 R8 mapping 重映射。
        create("capture") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // 大屏导航（NavigationSuiteScaffold）：NavigationBar / Rail / Drawer 自适应
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite:1.5.0")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.core:core-ktx:1.19.0")
    // 启动页（SplashScreen API）
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    // LifecycleEventEffect / LocalLifecycleOwner：页面恢复时重新检查权限状态
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    // 实况长按预览：Google 官方 Media3 / ExoPlayer（渲染到 TextureView，不新增权限、不联网）
    implementation("androidx.media3:media3-exoplayer:1.11.1")
}
