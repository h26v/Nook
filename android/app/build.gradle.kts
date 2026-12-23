import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Back end selection. Set in gradle.properties, local.properties or with -P:
//   nook.backend=fake       in-memory demo data, works offline (default)
//   nook.backend=remote     REST + WebSocket server at nook.serverUrl
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun nookProp(name: String, default: String): String =
    (project.findProperty(name) as String?) ?: localProps.getProperty(name) ?: default

val nookBackend = nookProp("nook.backend", "fake")
val nookServerUrl = nookProp("nook.serverUrl", "http://10.0.2.2:8080")

// Demo data, or a server on this computer or the local network: the version then says "dev" (0.2.0dev),
// so such a build is not mistaken for one that talks to the real server.
val localServer = Regex("""https?://(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.).*""")
val isDevBuild = nookBackend != "remote" || localServer.matches(nookServerUrl)

android {
    namespace = "vn.ltdd.nook"
    compileSdk = 36

    defaultConfig {
        applicationId = "vn.ltdd.nook"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0" + if (isDevBuild) "dev" else ""

        buildConfigField("boolean", "USE_FAKE_BACKEND", (nookBackend != "remote").toString())
        buildConfigField("String", "SERVER_URL", "\"$nookServerUrl\"")
        // Debug builds show the demo account on the sign-in screen and may talk to a plain-HTTP server on the LAN.
        buildConfigField("boolean", "SHOW_DEMO_HINT", nookProp("nook.demoHint", "true"))
        manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config_dev"
        // Release builds update themselves from the server. Debug builds have another signature, so they could not.
        buildConfigField("boolean", "SELF_UPDATE", nookProp("nook.selfUpdate", "false"))
    }

    // Release signing reads android/keystore.properties (never committed). Without it, release builds
    // fall back to the debug key so CI and fresh clones still build. See README "Release APK".
    val keystoreFile = rootProject.file("keystore.properties")
    val releaseSigning = if (keystoreFile.exists()) {
        val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = rootProject.file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    } else {
        signingConfigs.getByName("debug")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = releaseSigning
            // Release builds hide the demo password and only allow HTTPS, unless asked for (e.g. a LAN demo):
            //   -Pnook.demoHint=true   -Pnook.allowHttp=true
            buildConfigField("boolean", "SHOW_DEMO_HINT", nookProp("nook.demoHint", "false"))
            buildConfigField("boolean", "SELF_UPDATE", nookProp("nook.selfUpdate", "true"))
            manifestPlaceholders["networkSecurityConfig"] =
                if (nookProp("nook.allowHttp", "false") == "true") "@xml/network_security_config_dev" else "@xml/network_security_config"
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

    // Multi-language: AGP generates locales_config from the values-xx directories.
    androidResources {
        generateLocaleConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.05.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")

    // Emoji picker for the chat input.
    implementation("androidx.emoji2:emoji2-emojipicker:1.6.0")

    // Networking: REST with Retrofit, realtime with an OkHttp WebSocket.
    implementation("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:3.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")

    // Media: Coil for images, Media3 ExoPlayer for voice notes.
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")

    // Calls.
    implementation("io.getstream:stream-webrtc-android:1.3.9")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.1.0")
}
