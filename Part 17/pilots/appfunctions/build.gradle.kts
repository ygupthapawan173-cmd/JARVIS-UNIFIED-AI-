plugins {
    id("com.android.application") version "9.1.0"
    id("com.google.devtools.ksp") version "2.3.15"
}

// Separate build; do not include this in the main JARVIS Gradle settings.
android {
    namespace = "com.jarvis.assistant.appfunctionspilot"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.jarvis.assistant.appfunctionspilot"
        minSdk = 36
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.appfunctions:appfunctions:1.0.0")
    ksp("androidx.appfunctions:appfunctions-compiler:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
