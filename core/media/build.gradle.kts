plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "app.stiksound.core.media"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:domain"))
    implementation(project(":core:rust-bridge"))
    implementation(project(":core:data"))

    api(libs.androidx.media3.exoplayer)
    api(libs.androidx.media3.transformer)
    api(libs.androidx.media3.effect)
    api(libs.androidx.media3.common)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.mlkit.segmentation.selfie)
    implementation(libs.mlkit.subject.segmentation)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
