plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.superislandcutout"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.superislandcutout"
        // WindowInsets.Type.displayCutout() 需要 API 30；平板 7 Ultra 为 Android 15
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // 先关闭混淆：Hook 类名被混淆会导致 xposed_init 找不到入口
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // 只编译期可见，运行时由 LSPosed 提供，绝不能打进 APK
    compileOnly("de.robv.android.xposed:api:82")
}
