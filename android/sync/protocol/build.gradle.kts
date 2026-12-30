import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

dependencies {
    api(project(":core"))
    api(libs.coroutines.core)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(testFixtures(project(":core")))
}

val contract = rootProject.layout.projectDirectory.dir("../contract")
val repository = rootProject.layout.projectDirectory.dir("..")
tasks.test {
    // The real server runs in Node: a change there has to run these tests again.
    for (folder in listOf("contract/vectors", "contract/generated", "contract/src", "server/src", "tools/src")) {
        inputs.dir(repository.dir(folder)).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    systemProperty("contract", contract.asFile.path)
    systemProperty("repository", repository.asFile.path)
}
