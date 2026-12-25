import java.util.Properties
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Load local.properties
val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")

if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { input ->
        localProperties.load(input)
    }
}

// Load keystore.properties if present
val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")

if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use { input ->
        keystoreProperties.load(input)
    }
}

val tmdbToken = localProperties.getProperty(
    "TMDB_READ_ACCESS_TOKEN",
    ""
)

// Release signing configuration lookup - supports both storeFile/keyAlias and RELEASE_KEYSTORE_FILE styles
val releaseKeystoreFile = keystoreProperties.getProperty("RELEASE_KEYSTORE_FILE")
    ?: keystoreProperties.getProperty("storeFile")
    ?: localProperties.getProperty("RELEASE_KEYSTORE_FILE")
    ?: localProperties.getProperty("storeFile")
    ?: System.getenv("RELEASE_KEYSTORE_FILE")
    ?: System.getenv("STORE_FILE")

val releaseKeystorePassword = keystoreProperties.getProperty("RELEASE_KEYSTORE_PASSWORD")
    ?: keystoreProperties.getProperty("storePassword")
    ?: localProperties.getProperty("RELEASE_KEYSTORE_PASSWORD")
    ?: localProperties.getProperty("storePassword")
    ?: System.getenv("RELEASE_KEYSTORE_PASSWORD")
    ?: System.getenv("STORE_PASSWORD")

val releaseKeyAlias = keystoreProperties.getProperty("RELEASE_KEY_ALIAS")
    ?: keystoreProperties.getProperty("keyAlias")
    ?: localProperties.getProperty("RELEASE_KEY_ALIAS")
    ?: localProperties.getProperty("keyAlias")
    ?: System.getenv("RELEASE_KEY_ALIAS")
    ?: System.getenv("KEY_ALIAS")

val releaseKeyPassword = keystoreProperties.getProperty("RELEASE_KEY_PASSWORD")
    ?: keystoreProperties.getProperty("keyPassword")
    ?: localProperties.getProperty("RELEASE_KEY_PASSWORD")
    ?: localProperties.getProperty("keyPassword")
    ?: System.getenv("RELEASE_KEY_PASSWORD")
    ?: System.getenv("KEY_PASSWORD")

val keystoreFileObj = if (!releaseKeystoreFile.isNullOrEmpty()) {
    val f = file(releaseKeystoreFile)
    if (f.exists()) f else rootProject.file(releaseKeystoreFile)
} else null

val hasReleaseSigningConfig = keystoreFileObj != null &&
        keystoreFileObj.exists() &&
        !releaseKeystorePassword.isNullOrEmpty() &&
        !releaseKeyAlias.isNullOrEmpty() &&
        !releaseKeyPassword.isNullOrEmpty()

android {
    namespace = "com.example.diytvos"

    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.diytvos"
        minSdk = 28
        targetSdk = 37
        versionCode = 4
        versionName = "1.2.0"

        buildConfigField(
            "String",
            "TMDB_READ_ACCESS_TOKEN",
            "\"$tmdbToken\""
        )
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = keystoreFileObj
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            }
            optimization {
                enable = true
                packageScope = setOf(
                    "androidx.**",
                    "kotlin.**",
                    "kotlinx.**"
                )
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("io.coil-kt:coil-compose:2.7.0")

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
