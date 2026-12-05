plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
}

val atvRemoteVersionName =
  System.getenv("ATV_REMOTE_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "0.1.0"
val atvRemoteVersionCode = System.getenv("ATV_REMOTE_VERSION_CODE")?.toIntOrNull() ?: 1
val keystorePath = System.getenv("ATV_REMOTE_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
  namespace = "dev.sargunv.atvremote"
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }

  defaultConfig {
    applicationId = "dev.sargunv.atvremote"
    minSdk = 28
    targetSdk = 36
    versionCode = atvRemoteVersionCode
    versionName = atvRemoteVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    if (keystorePath != null) {
      create("release") {
        storeFile = file(keystorePath)
        storePassword = System.getenv("ATV_REMOTE_KEYSTORE_PASSWORD") ?: ""
        keyAlias = System.getenv("ATV_REMOTE_KEY_ALIAS") ?: ""
        keyPassword = System.getenv("ATV_REMOTE_KEY_PASSWORD") ?: ""
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      if (keystorePath != null) {
        signingConfig = signingConfigs.getByName("release")
      }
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

  testOptions { unitTests.isReturnDefaultValues = true }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.graphics.shapes)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)
  // JNA AAR is required on Android so libjnidispatch.so is packaged for UniFFI.
  implementation("${libs.jna.get()}@aar")

  debugImplementation(libs.androidx.compose.ui.tooling)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
