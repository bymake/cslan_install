import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // Consumer side: packages the profile that :cslan-baselineprofile generates into the APK.
    // Without this the profile is produced but never shipped.
    alias(libs.plugins.androidx.baselineprofile)
}

val firebaseConfig = file("google-services.json")
val hasFirebaseConfig = firebaseConfig.exists()

if (hasFirebaseConfig) {
    apply(plugin = "com.google.gms.google-services")
    apply(plugin = "com.google.firebase.crashlytics")
}

android {
    namespace = "app.pwhs.cslan"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        // One Play listing, three form factors. Play tells the artifacts apart by their
        // uses-feature requirements — leanback here, watch in :wearos, neither in :app — so each
        // needs its own versionCode band: phone 1-999, watch 1000+, TV 2000+.
        applicationId = "app.pwhs.universalinstaller"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 2118
        versionName = "1.23.01"

    }

    // 两个发行渠道各自固定签名；后续升级必须继续使用同一把密钥，否则无法覆盖安装。
    signingConfigs {
        create("publicKey") {
            storeFile = file("D:/github/and/olucc-key-qm/universal.jks")
            storePassword = "133205"
            keyAlias = "universal"
            keyPassword = "133205"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
        create("platformKey") {
            storeFile = file("D:/github/and/platform-key/platform.jks")
            storePassword = "android"
            keyAlias = "platform"
            keyPassword = "android"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    flavorDimensions += "channel"
    productFlavors {
        create("public") {
            dimension = "channel"
            applicationId = "app.cslan.install.public"
            signingConfig = signingConfigs.getByName("publicKey")
            buildConfigField("String", "VERSION_API_BASE_URL", "\"https://api.cslan.com/\"")
            buildConfigField("String", "VERSION_API_PACKAGE", "\"app.cslan.install.public\"")
            buildConfigField("String", "VERSION_API_CHANNEL", "\"\"")
            buildConfigField("String", "CHANNEL", "\"public\"")
        }
        create("privateAd") {
            dimension = "channel"
            applicationId = "app.cslan.install.private.ad"
            signingConfig = signingConfigs.getByName("platformKey")
            buildConfigField("String", "VERSION_API_BASE_URL", "\"https://api.cslan.com/\"")
            buildConfigField("String", "VERSION_API_PACKAGE", "\"app.cslan.install.private.ad\"")
            buildConfigField("String", "VERSION_API_CHANNEL", "\"\"")
            buildConfigField("String", "CHANNEL", "\"privateAd\"")
        }
        // 旧公签包名兼容升级桥：升级后 API 身份切到新包名 + publicLegacy 通道，实体包名不变。
        create("publicLegacy") {
            dimension = "channel"
            applicationId = "app.olucc.install.public"
            signingConfig = signingConfigs.getByName("publicKey")
            buildConfigField("String", "VERSION_API_BASE_URL", "\"https://api.cslan.com/\"")
            buildConfigField("String", "VERSION_API_PACKAGE", "\"app.cslan.install.public\"")
            buildConfigField("String", "VERSION_API_CHANNEL", "\"publicLegacy\"")
            buildConfigField("String", "CHANNEL", "\"publicLegacy\"")
        }
        // 旧智途爱东包名兼容升级桥：升级后 API 身份切到新包名 + privateAdLegacy 通道。
        create("privateAdLegacy") {
            dimension = "channel"
            applicationId = "app.olucc.install.private.ad"
            signingConfig = signingConfigs.getByName("platformKey")
            buildConfigField("String", "VERSION_API_BASE_URL", "\"https://api.cslan.com/\"")
            buildConfigField("String", "VERSION_API_PACKAGE", "\"app.cslan.install.private.ad\"")
            buildConfigField("String", "VERSION_API_CHANNEL", "\"privateAdLegacy\"")
            buildConfigField("String", "CHANNEL", "\"privateAdLegacy\"")
        }
        // 最老通用包兼容升级桥：原地升级为智途爱东版，随后 API 身份切到新包名 + universalLegacy 通道。
        create("universalLegacy") {
            dimension = "channel"
            applicationId = "app.pwhs.universalinstaller"
            signingConfig = signingConfigs.getByName("platformKey")
            buildConfigField("String", "VERSION_API_BASE_URL", "\"https://api.cslan.com/\"")
            buildConfigField("String", "VERSION_API_PACKAGE", "\"app.cslan.install.private.ad\"")
            buildConfigField("String", "VERSION_API_CHANNEL", "\"universalLegacy\"")
            buildConfigField("String", "CHANNEL", "\"universalLegacy\"")
        }
    }

    sourceSets {
        getByName("privateAdLegacy") {
            res.srcDirs("src/privateAd/res")
        }
        getByName("universalLegacy") {
            res.srcDirs("src/privateAd/res")
        }
    }

    buildTypes {
        release {
            // Compose generates thousands of small classes and lambdas; leaving R8 off shipped all
            // of them. Measured against Netflix's TV build (14 MB of dex) this module was at 73 MB.
            // On TV hardware that costs both startup and steady-state performance.
            isMinifyEnabled = true
            isShrinkResources = true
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        jniLibs {
            keepDebugSymbols.add("**/*.so")
        }
        resources {
            // 仅使用 X25519 / Ed25519 轻量级 API；Picnic 后量子参数与 X509 提示文案不会被读取。
            excludes += "org/bouncycastle/pqc/**"
            excludes += "org/bouncycastle/x509/CertPathReviewerMessages*.properties"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
        freeCompilerArgs = listOf("-XXLanguage:+PropertyParamAnnotationDefaultTargetMode")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":openhc"))
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    testImplementation(libs.junit)
    // Installs the packaged profile at first run on API 28-30, where the platform does not do
    // it itself. Already on the classpath transitively; declared so the dependency is explicit.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":cslan-baselineprofile"))
    implementation(libs.zxing.core)
    implementation(libs.zxing.android.embedded)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)

    if (hasFirebaseConfig) {
        implementation(platform(libs.firebase.bom))
        implementation(libs.firebase.analytics)
        implementation(libs.firebase.crashlytics)
    }

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
    debugImplementation(libs.androidx.ui.tooling)
}
