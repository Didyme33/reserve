import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Clé de publication, hors du dépôt : ~/.gradle/gradle.properties donne le chemin de son
// fichier de réglages (didyme.signing=…). Sans elle, la release ne se construit pas : mieux
// qu'un APK signé d'une autre clé, qu'Android refuserait d'installer par-dessus.
val releaseSigning = providers.gradleProperty("didyme.signing").orNull
    ?.let { path -> Properties().apply { file(path).inputStream().use { load(it) } } }

android {
    signingConfigs {
        create("release") {
            releaseSigning?.let { p ->
                storeFile = file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    namespace = "com.didyme.reserve"
    compileSdk = 35

    defaultConfig {
        // Pas de suffixe pour le debug : Verbatim et Touche s'adressent toujours à
        // « com.didyme.reserve.models ».
        applicationId = "com.didyme.reserve"
        minSdk = 29
        targetSdk = 35
        versionCode = 18
        versionName = "0.3.10"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Clé commune à Réserve, Verbatim, Glyphe et Touche : la permission « signature »
            // de Réserve ne s'accorde qu'aux applis signées comme elle.
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Aucune dépendance : rien qui puisse appeler le réseau en dehors de notre propre code.
dependencies {
    testImplementation(libs.junit)
    // org.json n'existe sur la JVM des tests que sous forme de bouchons vides.
    testImplementation("org.json:json:20240303")
}
