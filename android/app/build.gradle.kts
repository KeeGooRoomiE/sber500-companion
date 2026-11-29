import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

// One signing key for every published APK. Android installs an update only over an app signed
// with the same key; CI used to make a fresh debug key per run, so each release forced people to
// uninstall (losing local data). CI writes the key from the COMPANION_KEYSTORE_B64 secret;
// without it (local builds) the usual per-machine debug key is used.
val sharedKeystore = System.getenv("COMPANION_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }

val chatTestApiUrl = providers.gradleProperty("chatTestApiUrl").orElse("http://127.0.0.1:18080/").get()
val chatTestUri = URI(chatTestApiUrl)
require(
    chatTestUri.host != null && chatTestUri.userInfo == null && chatTestUri.rawPath == "/" &&
        chatTestUri.rawQuery == null && chatTestUri.rawFragment == null &&
        (chatTestUri.scheme == "https" || chatTestUri.scheme == "http" && chatTestUri.host == "127.0.0.1")
) { "chatTestApiUrl must be an HTTPS origin or http://127.0.0.1:18080/, with a trailing slash" }

// AppMetrica key never lives in the repo: CI passes it as an env var from a secret, local
// builds read it from local.properties (gitignored). Absent key = SDK stays off, which is how
// every build behaved until now.
// Channel this build is distributed through (rustore, apk, ...). Sent to /register as the install
// source when no deep link says otherwise; the RuStore artifact is built with INSTALL_SOURCE=rustore.
val installSource: String = System.getenv("INSTALL_SOURCE")?.takeIf { it.isNotBlank() } ?: "apk"
val appMetricaKey: String = System.getenv("APPMETRICA_KEY")
    ?: rootProject.file("local.properties").takeIf { it.exists() }
        ?.readLines()
        ?.firstOrNull { it.startsWith("appmetrica.key=") }
        ?.substringAfter('=')
        ?.trim()
    ?: ""

// RuStore Push project id (RuStore Console → push → Projects). Not a secret, but kept out of the
// repo like the other keys: CI env var or local.properties. Empty = push client stays off.
val rustorePushProjectId: String = System.getenv("RUSTORE_PUSH_PROJECT_ID")?.takeIf { it.isNotBlank() }
    ?: rootProject.file("local.properties").takeIf { it.exists() }
        ?.readLines()
        ?.firstOrNull { it.startsWith("rustore.push.project_id=") }
        ?.substringAfter('=')
        ?.trim()
    ?: ""

android {
    namespace = "ru.keegoo.companion"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.keegoo.companion"
        minSdk = System.getenv("MIN_SDK")?.toIntOrNull() ?: 29
        targetSdk = 35
        versionCode = 28
        versionName = "1.1.3-a9"
    }

    signingConfigs {
        if (sharedKeystore != null) {
            create("shared") {
                storeFile = sharedKeystore
                storePassword = System.getenv("COMPANION_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("COMPANION_KEY_ALIAS") ?: "companion"
                keyPassword = System.getenv("COMPANION_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (sharedKeystore != null) signingConfig = signingConfigs.getByName("shared")
            // 10.0.2.2 — localhost внутри Android-эмулятора
            buildConfigField("String", "API_BASE_URL", "\"https://api.94-183-236-169.sslip.io/\"")
            buildConfigField("String", "APPMETRICA_KEY", "\"$appMetricaKey\"")
            buildConfigField("String", "INSTALL_SOURCE", "\"$installSource\"")
            buildConfigField("String", "RUSTORE_PUSH_PROJECT_ID", "\"$rustorePushProjectId\"")
        }
        create("chatTest") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
            applicationIdSuffix = ".chat"
            versionNameSuffix = "-chat"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "API_BASE_URL", "\"$chatTestApiUrl\"")
            buildConfigField("String", "APPMETRICA_KEY", "\"\"")
            buildConfigField("String", "RUSTORE_PUSH_PROJECT_ID", "\"\"")
            buildConfigField("String", "INSTALL_SOURCE", "\"chat-test\"")
        }
        release {
            // R8 stays off: it renamed the fields of every Gson/Retrofit model (0.6.1–0.7.0 sent
            // {"a":…} to the server and parsed empty tokens → a registration storm, no forecasts).
            // The APK is small; if minify ever comes back, proguard-rules.pro keeps the models.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("String", "API_BASE_URL", "\"https://api.94-183-236-169.sslip.io/\"")
            buildConfigField("String", "APPMETRICA_KEY", "\"$appMetricaKey\"")
            buildConfigField("String", "INSTALL_SOURCE", "\"$installSource\"")
            buildConfigField("String", "RUSTORE_PUSH_PROJECT_ID", "\"$rustorePushProjectId\"")
            if (sharedKeystore != null) signingConfig = signingConfigs.getByName("shared")
        }
        create("chatPreview") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".chat.preview"
            versionNameSuffix = "-chat-preview"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "INSTALL_SOURCE", "\"chat-preview\"")
            buildConfigField("String", "RUSTORE_PUSH_PROJECT_ID", "\"\"")
            resValue("string", "chat_preview_app_name", "Companion Chat Preview")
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.health.connect)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.okhttp.logging)
    implementation(libs.datastore.preferences)
    implementation(libs.appmetrica.sdk)
    implementation("ru.rustore.sdk:pushclient:7.5.0")

    testImplementation("junit:junit:4.13.2")

    debugImplementation(libs.androidx.ui.tooling)
}
