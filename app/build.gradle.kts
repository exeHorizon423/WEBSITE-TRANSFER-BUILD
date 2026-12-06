import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

// Optional release signing: read from keystore.properties (git-ignored) or from
// environment variables set by CI from GitHub Secrets. Nothing is hard-coded.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(propName: String, envName: String): String? =
    (keystoreProps.getProperty(propName) ?: System.getenv(envName))?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "WTB_KEYSTORE_FILE")

android {
    namespace = "com.exehorizon.websitetransfer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.exehorizon.websitetransfer"
        minSdk = 26
        // targetSdk 28 is deliberate: Android 10+ blocks execve() of files in the app's
        // data directory for apps targeting 29+, and this app has to run downloaded
        // cloudflared / ngrok / node binaries. See docs/RUNTIME_SETUP.md.
        targetSdk = 28
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = signingValue("storePassword", "WTB_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "WTB_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "WTB_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (releaseStoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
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

    lint {
        // targetSdk 28 is intentional (see above)
        abortOnError = false
        disable += listOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }

    packaging {
        jniLibs {
            // keep native libs extracted on disk
            useLegacyPackaging = true
        }
    }
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            install("flask==3.0.3")
            install("requests==2.32.3")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    testImplementation("junit:junit:4.13.2")
}
