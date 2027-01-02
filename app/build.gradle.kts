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
        versionCode = 13
        versionName = "1.13"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".local"
        }
        release {
            optimization {
                enable = true
            }
        }
        create("localRelease") {
            initWith(getByName("release"))
            applicationIdSuffix = ".local"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
}