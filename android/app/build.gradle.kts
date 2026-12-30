import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

// Signing of your own. The file and the key never go in the repository.
val signing = Properties()
val signingFile = rootProject.file("keystore.properties")
if (signingFile.exists()) signingFile.inputStream().use { signing.load(it) }

// Where the server and the web are, and the project of Firebase. Without `app.properties` the release version has no friends, and it says so:
//   server=https://…    web=https://…    fcm=projectId|appId|apiKey|senderId
val own = Properties()
val ownFile = file("app.properties")
if (ownFile.exists()) ownFile.inputStream().use { own.load(it) }
fun own(key: String, usual: String = "") = own.getProperty(key, usual).trim()
fun text(value: String) = "\"$value\""

android {
    namespace = "app.ringawake"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "app.ringawake"
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        versionName = "0.1.1"
        buildConfigField("String", "SERVER", text(own("server")))
        buildConfigField("String", "WEB", text(own("web")))
        buildConfigField("String", "FCM", text(own("fcm")))
        // A name that can never exist (RFC 2606), while there is no web.
        manifestPlaceholders["webHost"] = own("web").removePrefix("https://").trimEnd('/').ifEmpty { "ringawake.invalid" }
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
        debug {
            // `npm run dev` and `npm run web` on this computer, seen from the emulator.
            buildConfigField("String", "SERVER", text(own("server", "http://10.0.2.2:8797")))
            buildConfigField("String", "WEB", text(own("web", "http://10.0.2.2:5173")))
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without your own key, the debug one: good for testing on your phone, not for publishing.
            signingConfig = signingConfigs.getByName(if (signingFile.exists()) "own" else "debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // The photographs of the screens: `-Pphotos` writes them again, without it they are not taken.
                it.systemProperty("roborazzi.test.record", project.hasProperty("photos").toString())
                it.maxHeapSize = "1g"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":sync"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.serialization.json)
    // The QR is made and read here, without any service.
    implementation(libs.zxing)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.compose)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
