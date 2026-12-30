plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "nl.daglog.recorder"
    compileSdk = 35

    val envVersionCode = System.getenv("DAGLOG_VERSION_CODE")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val envVersionName = System.getenv("DAGLOG_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "2.0.0"
    val envGithubRepo = System.getenv("DAGLOG_GITHUB_REPO")?.trim()?.takeIf {
        Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(it)
    }.orEmpty()
    val defaultUpdateFeedUrl = if (envGithubRepo.isNotEmpty()) {
        "https://github.com/$envGithubRepo/releases/download/latest/latest.json"
    } else {
        ""
    }

    val ksPath = System.getenv("DAGLOG_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
    val ksFile = ksPath?.let { file(it) }?.takeIf { it.exists() }
    val ksPass = System.getenv("DAGLOG_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
    val keyAliasEnv = System.getenv("DAGLOG_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    val keyPass = System.getenv("DAGLOG_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    val hasPersistentKeystore = ksFile != null && ksPass != null && keyAliasEnv != null && keyPass != null

    defaultConfig {
        applicationId = "nl.daglog.recorder"
        minSdk = 26
        targetSdk = 35
        versionCode = envVersionCode
        versionName = envVersionName

        // Standaardbackend-URL (pas aan in de app-instellingen naar jouw gepubliceerde Daglog-URL)
        buildConfigField(
            "String",
            "DEFAULT_SERVER_URL",
            "\"https://daglog.ai.studio\""
        )
        // Automatisch ingevuld door GitHub Actions zodat de app rechtstreeks updates van GitHub haalt
        buildConfigField(
            "String",
            "DEFAULT_UPDATE_FEED_URL",
            "\"$defaultUpdateFeedUrl\""
        )
    }

    signingConfigs {
        if (hasPersistentKeystore) {
            create("persistent") {
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = keyAliasEnv
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasPersistentKeystore) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasPersistentKeystore) {
                signingConfig = signingConfigs.getByName("persistent")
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
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.11.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
