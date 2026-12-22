plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
}

android {
    namespace = "ch.nutrisnap.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "ch.nutrisnap.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Als Ressource statt in BuildConfig: So muss der Code nicht für jede Laufnummer neu übersetzt werden.
        resValue("integer", "build_number", System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        buildConfigField("String", "GROQ_API_KEY",
            "\"${System.getenv("GROQ_API_KEY") ?: ""}\""  )
        buildConfigField("String", "GROK_API_KEY",
            "\"${System.getenv("GROK_API_KEY") ?: ""}\""  )
        buildConfigField("String", "GEMINI_API_KEY",
            "\"${System.getenv("GEMINI_API_KEY") ?: ""}\""  )
        buildConfigField("String", "ZENMUX_API_KEY",
            "\"${System.getenv("ZENMUX_API_KEY") ?: ""}\""  )
        buildConfigField("String", "CLOUDFLARE_ACCOUNT_ID",
            "\"${System.getenv("CLOUDFLARE_ACCOUNT_ID") ?: ""}\""  )
        buildConfigField("String", "CLOUDFLARE_API_TOKEN",
            "\"${System.getenv("CLOUDFLARE_API_TOKEN") ?: ""}\""  )
        buildConfigField("String", "USDA_API_KEY",
            "\"${System.getenv("USDA_API_KEY") ?: ""}\""  )
        buildConfigField("String", "NUTRITIONIX_APP_ID",
            "\"${System.getenv("NUTRITIONIX_APP_ID") ?: ""}\""  )
        buildConfigField("String", "NUTRITIONIX_API_KEY",
            "\"${System.getenv("NUTRITIONIX_API_KEY") ?: ""}\""  )
        buildConfigField("String", "SUPABASE_URL",
            "\"${System.getenv("SUPABASE_URL") ?: ""}\""  )
        buildConfigField("String", "SUPABASE_ANON_KEY",
            "\"${System.getenv("SUPABASE_ANON_KEY") ?: ""}\""  )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures { compose = true; buildConfig = true }

    buildTypes {
        debug {
            // Der CI-Build ist die App auf dem Handy. Als «debuggable» führt Android sie ohne seine
            // Optimierungen aus, und Compose ruckelt. Lokal bleibt alles wie gewohnt debugbar.
            if (System.getenv("CI") != null) {
                isDebuggable = false
                // Ohne die Emulator-Architekturen x86/x86_64 (59 MB native Bibliotheken).
                ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            }
        }
        release {
            isMinifyEnabled = true
            // R8 entfernt ungenutzte Klassen bereits; ohne Resource-Shrinking bleiben
            // die Drawables/Strings der grossen Abhängigkeiten (material-icons-extended,
            // ML Kit, iText) trotzdem vollständig im APK.
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    lint {
        // Nur echte Fehler (z. B. API-Level, fehlende Berechtigung) stoppen den Build,
        // Warnungen landen im Report.
        abortOnError = true
        ignoreTestSources = true
        warningsAsErrors = false
        checkReleaseBuilds = false
        // Reine Formatfrage, soll den Build nicht stoppen.
        warning += "SuspiciousIndentation"
        textReport = true
    }

    packaging {
        // Native Bibliotheken gepackt ausliefern: kleinerer Download, entpackt wird beim Installieren.
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/DEPENDENCIES"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.gson)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.sqlite.framework) // mitgelieferter Lebensmittel-Katalog (FoodCatalog)
    ksp(libs.androidx.room.compiler)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jsoup)
    implementation(libs.coil.compose)
    implementation(libs.android.image.cropper)
    implementation(libs.okhttp)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation("com.google.guava:guava:33.2.1-android")
    implementation(libs.mlkit.barcode)
    implementation(libs.mlkit.image.labeling)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.health.connect)
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.ktor.client.android)
    // Feature 6: PDF-Wochen-/Monatsreport
    implementation("com.itextpdf:layout:7.2.5") {
        exclude(group = "org.bouncycastle")
    }
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
