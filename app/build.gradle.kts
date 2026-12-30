import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.arif.soundenhance"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.arif.soundenhance"
        minSdk = 28
        targetSdk = 37
        versionCode = 11
        versionName = "1.11"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Opt in locally for Android Studio Run. Preserve injected distribution signing.
    val localProperties = Properties()
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use {
        localProperties.load(it)
    }
    if (localProperties.getProperty("purewave.localReleaseSigning").toBoolean() &&
        !providers.gradleProperty("android.injected.signing.store.file").isPresent
    ) {
        buildTypes.named("release") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}