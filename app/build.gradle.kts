plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.hearthrough"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.hearthrough"
        minSdk = 24
        targetSdk = 34
        versionCode = 25
        versionName = "1.25"
    }

    dependencies {
        testImplementation("junit:junit:4.13.2")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
