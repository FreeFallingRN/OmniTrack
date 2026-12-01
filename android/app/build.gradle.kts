import com.android.build.api.dsl.ApplicationExtension
import java.util.Base64
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
    val localFile = rootProject.file("local.properties")
    if (localFile.exists()) {
        localFile.inputStream().use { load(it) }
    }
}

val supabaseUrl: String = (localProperties.getProperty("SUPABASE_URL")
    ?: System.getenv("SUPABASE_URL") ?: "").trim()
val supabaseAnonKey: String = (localProperties.getProperty("SUPABASE_ANON_KEY")
    ?: System.getenv("SUPABASE_ANON_KEY") ?: "").trim()

fun lokiProperty(name: String, default: String = ""): String =
    (System.getenv(name) ?: localProperties.getProperty(name) ?: default).trim()

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r") + "\""

val lokiToken = lokiProperty("GRAFANA_LOKI_TOKEN")
val lokiUrl = lokiProperty("GRAFANA_LOKI_URL", "https://logs-prod-050-prod-eu-west-4.grafana.net/loki/api/v1/push")
val lokiUser = lokiProperty("GRAFANA_LOKI_USER", "1901073")

// Resolve or auto-decode keystore file
val releaseStoreFile = rootProject.file("omnitrack-release.jks")
val rawBase64Secret = System.getenv("KEYSTORE_BASE64") ?: ""

if ((!releaseStoreFile.exists() || releaseStoreFile.length() == 0L) && rawBase64Secret.isNotBlank()) {
    try {
        val cleanBase64 = rawBase64Secret.replace("\r", "").replace("\n", "").replace(" ", "").trim()
        val decodedBytes = Base64.getDecoder().decode(cleanBase64)
        releaseStoreFile.writeBytes(decodedBytes)
    } catch (e: Exception) {
        logger.error("Failed to decode KEYSTORE_BASE64 environment variable: ${e.message}")
    }
}

// Distinct variable names to prevent Kotlin DSL receiver shadowing inside SigningConfig scope
val releaseStorePassword: String = (localProperties.getProperty("KEYSTORE_PASSWORD")
    ?: System.getenv("KEYSTORE_PASSWORD") ?: "").trim()
val releaseKeyAlias: String = (localProperties.getProperty("KEY_ALIAS")
    ?: (localProperties.getProperty("KEYSTORE_ALIAS")
        ?: (System.getenv("KEY_ALIAS") ?: (System.getenv("KEYSTORE_ALIAS") ?: "")))).trim()
val releaseKeyPassword: String = (localProperties.getProperty("KEY_PASSWORD")
    ?: System.getenv("KEY_PASSWORD") ?: "").trim()

extensions.configure<ApplicationExtension> {
    namespace = "com.omnitrack.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.omnitrack.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "2.1.2.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
        buildConfigField("String", "GRAFANA_LOKI_TOKEN", buildConfigString(lokiToken))
        buildConfigField("String", "GRAFANA_LOKI_URL", buildConfigString(lokiUrl))
        buildConfigField("String", "GRAFANA_LOKI_USER", buildConfigString(lokiUser))
    }

    val releaseSigningConfig = signingConfigs.create("release") {
        storeFile = releaseStoreFile
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = releaseSigningConfig
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.graphics)
    implementation(libs.androidx.compose.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.material3)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.documentfile)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.ktor.client.android)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.coil.compose)

    implementation(libs.ktor.client.cio)
}