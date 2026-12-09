plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.networklayer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.networklayer"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["useTestStorageService"] = "true"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // NO networking or JSON libraries: the app uses only the built-in Android framework
    // (java.net.HttpURLConnection, org.json, android.app.Activity, java.util.concurrent).

    // Unit tests on the JVM: org.json is part of Android but only stubbed on the JVM, so tests
    // need a real implementation. The fake HTTP server in the tests is a plain java.net.ServerSocket.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")

    // Instrumented UI test (emulator)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test.services:storage:1.5.0")
    androidTestUtil("androidx.test.services:test-services:1.5.0")
}
