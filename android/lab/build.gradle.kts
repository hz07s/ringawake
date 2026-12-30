import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// Signing of your own. The file and the key never go in the repository.
val signing = Properties()
val signingFile = rootProject.file("keystore.properties")
if (signingFile.exists()) signingFile.inputStream().use { signing.load(it) }

android {
    namespace = "app.ringawake.lab"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        // Ends in `.lab` so that it can live next to the final app.
        applicationId = "app.ringawake.lab"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }
    androidResources { localeFilters += listOf("es") }
    signingConfigs {
        if (signingFile.exists()) create("own") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without your own key, the debug one: good for testing on your phone, not for publishing.
            signingConfig = signingConfigs.getByName(if (signingFile.exists()) "own" else "debug")
        }
        // Only for the emulator: `sync` against the server and the fake FCM of this computer, shrunk like the final app.
        create("trial") {
            initWith(getByName("release"))
            matchingFallbacks += "debug"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":ring"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    "trialImplementation"(project(":sync"))
    testImplementation(libs.junit)
}
