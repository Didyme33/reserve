plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.didyme.reserve"
    compileSdk = 35

    defaultConfig {
        // Pas de suffixe pour le debug : Verbatim et Touche s'adressent toujours à
        // « com.didyme.reserve.models ».
        applicationId = "com.didyme.reserve"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Même certificat que Verbatim, Glyphe et Touche : indispensable pour la
            // permission « signature » qui réserve les modèles à ces apps.
            signingConfig = signingConfigs.getByName("debug")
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
