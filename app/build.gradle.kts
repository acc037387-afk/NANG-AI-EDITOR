plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "vn.nang.aieditor"
    compileSdk = 35

    defaultConfig {
        applicationId = "vn.nang.aieditor"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "1.3.1"
        buildConfigField("String", "BUILD_TIME", "\"${System.currentTimeMillis()}\"")
    }

    // ─────────────────────────────────────────────────────────────────────
    // CHỮ KÝ CỐ ĐỊNH — sửa lỗi "Không cài đè lên được / xung đột"
    //
    // Trước 1.3.1: không có signingConfig nào ⇒ Gradle tự sinh debug keystore
    // trên MÁY BUILD. Mỗi lần build ở máy khác là một chữ ký khác, nên Android
    // từ chối cài đè (INSTALL_FAILED_UPDATE_INCOMPATIBLE).
    //
    // Nay dùng keystore cố định nằm trong repo ⇒ MỌI bản build đều cùng chữ ký,
    // cài đè lên nhau bình thường. Có thể ghi đè bằng biến môi trường khi cần.
    // ─────────────────────────────────────────────────────────────────────
    signingConfigs {
        create("nang") {
            storeFile = rootProject.file("nang-release.jks")
            storePassword = System.getenv("NANG_STORE_PASSWORD") ?: "nang2024"
            keyAlias = System.getenv("NANG_KEY_ALIAS") ?: "nang"
            keyPassword = System.getenv("NANG_KEY_PASSWORD") ?: "nang2024"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    buildTypes {
        debug {
            // Cũng ký bằng keystore cố định để APK debug cài đè được lên bản trước.
            signingConfig = signingConfigs.getByName("nang")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("nang")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
