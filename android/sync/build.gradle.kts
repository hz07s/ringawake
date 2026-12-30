plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.ringawake.sync.android"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":ring"))
    api(project(":sync:protocol"))
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.messaging.directboot)
    // The type of a parameter of `Account`; the fake FCM of the debug version uses it too.
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
}
