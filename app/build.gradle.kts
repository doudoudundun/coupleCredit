import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}

fun localConfig(name: String, defaultValue: String = ""): String {
    return localProperties.getProperty(name, defaultValue)
}

android {
    namespace = "com.example.couplecredit"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.couplecredit"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "PRIVATE_API_BASE_URL", "\"${localConfig("PRIVATE_API_BASE_URL")}\"")
        buildConfigField("String", "PRIVATE_API_INVITE_CODE", "\"${localConfig("PRIVATE_API_INVITE_CODE")}\"")
    }

    val releaseStoreFilePath = localConfig("RELEASE_STORE_FILE").trim()
    val hasCustomReleaseKeystore = releaseStoreFilePath.isNotEmpty()
        && file(releaseStoreFilePath).isFile
        && localConfig("RELEASE_STORE_PASSWORD").isNotEmpty()
        && localConfig("RELEASE_KEY_ALIAS").isNotEmpty()
        && localConfig("RELEASE_KEY_PASSWORD").isNotEmpty()

    signingConfigs {
        if (hasCustomReleaseKeystore) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = localConfig("RELEASE_STORE_PASSWORD")
                keyAlias = localConfig("RELEASE_KEY_ALIAS")
                keyPassword = localConfig("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasCustomReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                // Local sideload fallback: shares debug keystore so `adb install -r` upgrades
                // smoothly in-place over existing Debug installs without losing local user data.
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt"
            )
        }
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {

    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    
    // Room 数据库依赖（runtime 与 compiler 统一对齐 2.7.2）
    implementation("androidx.room:room-runtime:2.7.2")
    annotationProcessor("androidx.room:room-compiler:2.7.2")
    
    // 添加图表库依赖
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")
    
    // 添加 Gson 依赖
    implementation("com.google.code.gson:gson:2.10.1")
    
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    
    // 图片加载库
    implementation("com.github.bumptech.glide:glide:4.15.1")
    
    // LocalBroadcastManager支持
    implementation("androidx.localbroadcastmanager:localbroadcastmanager:1.1.0")
    
    // SwipeRefreshLayout支持
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // 生物识别与设备锁屏凭据验证（账号保险箱解锁）
    implementation("androidx.biometric:biometric:1.1.0")

    // Firebase Cloud Messaging
    implementation("com.google.firebase:firebase-messaging:24.1.1")
}

if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}
