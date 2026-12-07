plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    jacoco
}

android {
    namespace = "com.example.textextracter"
    compileSdk = 35

    defaultConfig {
        applicationId = "traos.pockettriage"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("enterprise") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("boolean", "ENABLE_SMS_ACCESS", "true")
        }
        create("playStore") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_SMS_ACCESS", "false")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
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
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.material)
    implementation(libs.genai.prompt)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
