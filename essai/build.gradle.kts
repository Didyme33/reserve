import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// « Essai de prêt » : vérifie sur le téléphone qu'une autre app peut emprunter les modèles de
// Réserve et les faire tourner (voix Piper par sherpa-onnx, Gemma 4 par LiteRT-LM). Le code de
// `com.didyme.reserve.client` (et `cpp/reserve_fs.c`) est celui que reprendront Verbatim et Touche.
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

    namespace = "com.didyme.reserve.essai"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.didyme.reserve.essai"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        ndk { abiFilters += if (project.hasProperty("pixel")) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64") }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Clé commune à Réserve, Verbatim, Glyphe et Touche : la permission « signature »
            // de Réserve ne s'accorde qu'aux applis signées comme elle.
            signingConfig = signingConfigs.getByName("release")
        }
    }

    packaging {
        jniLibs {
            // Les API C et C++ de sherpa-onnx ne servent pas (on passe par son JNI).
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}


// LiteRT 2.x tire les bibliothèques Google Play (livraison de modèles par le Play Store) : jamais utilisées.
configurations.configureEach {
    exclude(group = "com.google.android.play")
    exclude(group = "com.google.android.gms")
}
dependencies {
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
}
