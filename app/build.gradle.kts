import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  // Screenshot della grafica in CI (nessun telefono necessario).
  id("app.cash.paparazzi") version "2.0.0-alpha05.1"
}

// Firma stabile: in CI il keystore arriva dai secret di GitHub, cosi' ogni APK nuovo
// si installa sopra il precedente senza disinstallare. In locale, se mancano, usa la firma debug.
val ciKeystore = System.getenv("SIGNING_KEYSTORE_PATH")?.let { file(it) }?.takeIf { it.exists() }

android {
  namespace = "dev.martucc.raybanclaude"
  compileSdk { version = release(37) { minorApiLevel = 2 } }

  defaultConfig {
    applicationId = "dev.martucc.raybanclaude"
    minSdk = 31
    targetSdk = 36
    versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
    versionName = "0.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"

    // Developer Mode dell'app Meta AI: niente attestazione, gli ID possono essere "0".
    manifestPlaceholders["mwdat_application_id"] = "0"
    manifestPlaceholders["mwdat_client_token"] = "0"

    ndk { abiFilters += listOf("arm64-v8a") }
  }

  signingConfigs {
    if (ciKeystore != null) {
      create("ci") {
        storeFile = ciKeystore
        storePassword = System.getenv("SIGNING_STORE_PASSWORD")
        keyAlias = System.getenv("SIGNING_KEY_ALIAS")
        keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      signingConfig =
          if (ciKeystore != null) signingConfigs.getByName("ci")
          else signingConfigs.getByName("debug")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  packaging {
    resources {
      excludes +=
          setOf(
              "/META-INF/{AL2.0,LGPL2.1}",
              "/META-INF/DEPENDENCIES",
              "/META-INF/LICENSE*",
              "/META-INF/NOTICE*",
              "/META-INF/INDEX.LIST",
              "/META-INF/*.kotlin_module",
              "/META-INF/versions/**",
          )
    }
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.material3)
  implementation(libs.androidx.material.icons.extended)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.exifinterface)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.mwdat.core)
  implementation(libs.mwdat.camera)
  implementation(libs.mwdat.speech)
  implementation(libs.androidx.core.ktx)
  implementation(libs.okhttp)
  implementation(libs.vosk.android)
  implementation(libs.commons.compress)
  implementation(libs.health.connect)
  testImplementation("junit:junit:4.13.2")
  testImplementation("com.squareup.okhttp3:mockwebserver:5.5.1")
  // org.json vero (quello di android.jar nei test e' solo uno stub).
  testImplementation("org.json:json:20260814")
}
