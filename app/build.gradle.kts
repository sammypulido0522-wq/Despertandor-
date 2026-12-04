plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.samuel.despertador"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.samuel.despertador"
        minSdk = 26          // Android 8.0 o más nuevo
        targetSdk = 35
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

// La app no usa librerías externas: solo Android y Kotlin.
// Así hay menos cosas que se puedan dañar con las actualizaciones.
