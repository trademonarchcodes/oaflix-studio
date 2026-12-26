plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}
android {
    namespace = "com.devlyon.oaflixstudio"
    compileSdk = 35
    defaultConfig {
        buildConfigField("String", "UPDATE_MANIFEST_URL", "\"https://raw.githubusercontent.com/trademonarchcodes/oaflix-studio/main/update.json\"")
        applicationId = "com.devlyon.oaflixstudio"
        minSdk = 23
        targetSdk = 35
        versionCode = System.getenv("OAFLIX_STUDIO_VERSION_CODE")?.toIntOrNull() ?: 211
        versionName = System.getenv("OAFLIX_STUDIO_VERSION_NAME") ?: "1.0.211"
    }
    signingConfigs {
        create("release") {
            val path = System.getenv("STUDIO_KEYSTORE_PATH")
            if (!path.isNullOrBlank()) storeFile = file(path)
            storePassword = System.getenv("STUDIO_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("STUDIO_KEY_ALIAS")
            keyPassword = System.getenv("STUDIO_KEY_PASSWORD")
        }
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:34.17.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.android.play:app-update:2.1.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    testImplementation("junit:junit:4.13.2")
}
