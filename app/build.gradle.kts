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
        versionCode = 100
        versionName = "11.6"
    }

    // Signature stable (indispensable pour que les mises à jour s'installent par-dessus) :
    // la clé n'est jamais dans Git ; elle est fournie par variables d'environnement
    // (GitHub Actions : secret SIGNING_KEYSTORE_B64 ; sur le PC : apk\signing\musicmanu-signing.keystore).
    val ks = System.getenv("MUSICMANU_KEYSTORE")
    signingConfigs {
        if (ks != null) create("musicmanu") {
            storeFile = file(ks)
            storePassword = System.getenv("MUSICMANU_KEYSTORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("MUSICMANU_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("MUSICMANU_KEYSTORE_PASSWORD") ?: "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ks != null) signingConfig = signingConfigs.getByName("musicmanu")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    // Lecture du texte des PDF pour la recherche (gratuit, licence Apache 2.0, hors ligne)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Tests du calcul des lumières (sur l'ordinateur, pas dans l'APK)
    testImplementation("junit:junit:4.13.2")
    // Tests de la sauvegarde : vraie base SQLite, vrais réglages et fichiers, sans appareil
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Sinon, uniquement le framework Android
// (PdfRenderer pour l'affichage, PdfDocument pour l'export fusionné).
