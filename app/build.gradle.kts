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
        versionCode = 2
        versionName = "2.0"
    }

    // Llave de firma fija: así cada versión nueva se instala encima de la anterior sin desinstalar.
    // Es una llave de prueba (está en el proyecto). Antes de compartir la app con mucha gente,
    // conviene cambiarla por una privada guardada en los "Secrets" de GitHub.
    signingConfigs {
        create("compartida") {
            storeFile = file("despertador.keystore")
            storePassword = "despertador"
            keyAlias = "despertador"
            keyPassword = "despertador"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("compartida")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("compartida")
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
