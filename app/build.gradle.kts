plugins {
    id("com.android.application")
}

android {
    namespace = "com.marco.tracker"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.marco.tracker"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    flavorDimensions += "role"
    productFlavors {
        create("collector") {
            dimension = "role"
        }
        create("receiver") {
            dimension = "role"
            applicationIdSuffix = ".receiver"
            versionNameSuffix = "-receiver"
        }
    }
}

dependencies {
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
