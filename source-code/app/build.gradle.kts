plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.lotverp.shaketorch"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.lotverp.shaketorch"
        minSdk = 24
        targetSdk = 34
        versionCode = 7
        versionName = "2.3"
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
        }
        create("fdroid") {
            dimension = "distribution"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo {
                include = false
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.dynamicanimation)
    implementation(libs.material)
    testImplementation(libs.junit)
}
