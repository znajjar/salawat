import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun propOrDefault(key: String, default: String): String {
    val cliProp = (project.findProperty(key) as String?)?.trim()?.takeIf { it.isNotEmpty() }
    val raw = cliProp ?: localProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() } ?: default
    return raw.replace("\"", "\\\"")
}

fun isLoopbackOrEmulatorServerUrl(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return false
    val parsedHost = try {
        val normalized = if ("://" in trimmed) trimmed else "http://$trimmed"
        URI(normalized).host?.lowercase()
    } catch (_: Exception) {
        null
    }
    if (parsedHost != null) {
        val bareHost = parsedHost.removePrefix("[").removeSuffix("]")
        return bareHost == "10.0.2.2" ||
            bareHost == "localhost" ||
            bareHost == "127.0.0.1" ||
            bareHost == "::1" ||
            bareHost == "0.0.0.0" ||
            bareHost.startsWith("127.")
    }
    val lower = trimmed.lowercase()
    return lower.contains("://10.0.2.2") ||
        lower.contains("://localhost") ||
        lower.contains("://127.0.0.1") ||
        lower.contains("://[::1]")
}

fun resolveServerUrlProp(key: String, default: String): String {
    val cliProp = (project.findProperty(key) as String?)?.trim()?.takeIf { it.isNotEmpty() }
    if (cliProp != null) {
        return cliProp.replace("\"", "\\\"")
    }
    val localProp = localProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
    val resolved = if (localProp != null && isLoopbackOrEmulatorServerUrl(localProp)) {
        logger.warn(
            "WARNING: Ignoring loopback/emulator $key='$localProp' from android/local.properties; " +
                "falling back to '$default'. Pass -P$key=$localProp explicitly on the Gradle CLI for emulator testing."
        )
        default
    } else {
        localProp ?: default
    }
    return resolved.replace("\"", "\\\"")
}

android {
    namespace = "com.salawat.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.salawat.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 22
        versionName = "0.16.2"

        buildConfigField(
            "String",
            "GOOGLE_WEB_CLIENT_ID",
            "\"${propOrDefault("GOOGLE_WEB_CLIENT_ID", "")}\""
        )
        buildConfigField(
            "String",
            "DEFAULT_SERVER_URL",
            "\"${resolveServerUrlProp("DEFAULT_SERVER_URL", "https://hudhud.znajjar.dev")}\""
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
