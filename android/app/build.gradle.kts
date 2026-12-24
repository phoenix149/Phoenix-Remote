import java.io.FileInputStream
import java.util.Base64
import java.util.Properties

// Phoenix Remote 0.1.3 — télécommande Android TV Remote v2
// avec appairage permanent.
// Package figé dès cette candidate pour les mises à jour
// par-dessus sans perdre l'appairage : fr.phoenix.remote
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signature durable Phoenix Remote : le keystore et son mot de
// passe vivent HORS du dépôt, dans le dossier personnel du
// mainteneur, jamais dans le code. Sans ce fichier, le build
// retombe sur la signature debug (à ne pas livrer).
val signingPropsFile = File(System.getProperty("user.home"), ".phoenix-remote-signing/keystore.properties")
val signingProps = Properties().apply {
    if (signingPropsFile.exists()) FileInputStream(signingPropsFile).use { load(it) }
}

android {
    namespace = "fr.phoenix.remote"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "fr.phoenix.remote"
        // Android 8 : AndroidKeyStore RSA + certificat auto-signé
        // fiables, NsdManager stable.
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.1.3"
    }

    signingConfigs {
        if (signingPropsFile.exists()) {
            create("phoenix") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signingPropsFile.exists()) {
                signingConfig = signingConfigs.getByName("phoenix")
            }
        }
        debug {
            if (signingPropsFile.exists()) {
                signingConfig = signingConfigs.getByName("phoenix")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    lint {
        // Lint vital désactivé pour les builds hors ligne sans
        // l'artefact lint-gradle dans le dépôt Maven local.
        checkReleaseBuilds = false
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    // Clone GitHub compilable : logo et icônes validés stockés en texte
    // base64 (src/main/logo-b64/), reconstruits à la compilation si les
    // WebP binaires sont absents (clone frais, aucun binaire au dépôt).
    sourceSets {
        getByName("main") {
            res.srcDir(layout.buildDirectory.dir("generated/logo-res"))
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
}

val reconstruireImages = tasks.register("reconstruireImages") {
    val racineB64 = layout.projectDirectory.dir("src/main/logo-b64").asFile
    val racineRes = layout.projectDirectory.dir("src/main/res").asFile
    val racineSortie = layout.buildDirectory.dir("generated/logo-res").get().asFile
    inputs.dir(racineB64)
    outputs.dir(racineSortie)
    doLast {
        racineB64.walkTopDown().filter { it.isFile && it.name.endsWith(".b64") }.forEach { source ->
            val relatif = source.relativeTo(racineB64).path.removeSuffix(".b64")
            val binairePresent = File(racineRes, relatif)
            val cible = File(racineSortie, relatif)
            if (binairePresent.exists()) {
                if (cible.exists()) cible.delete()
            } else {
                cible.parentFile.mkdirs()
                val texte = source.readText().replace(Regex("\\s"), "")
                cible.writeBytes(Base64.getDecoder().decode(texte))
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(reconstruireImages) }
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Resources") }
    .configureEach { dependsOn(reconstruireImages) }
