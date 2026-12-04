plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "fr.musicpdfs"
    compileSdk = 34

    defaultConfig {
        applicationId = "fr.musicpdfs"
        minSdk = 21          // Android 5.0 Lollipop
        targetSdk = 34
        versionCode = 39
        versionName = "5.5"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    // Lecture du texte des PDF pour la recherche (gratuit, licence Apache 2.0, hors ligne)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}

// Sinon, uniquement le framework Android
// (PdfRenderer pour l'affichage, PdfDocument pour l'export fusionné).
