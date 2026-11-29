import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing: the key and its passwords live outside git, in keystore.properties (ignored) or in
// AETHER_KEYSTORE_* environment variables. Without either, the release APK is built unsigned.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun secret(key: String, env: String): String? = signing.getProperty(key) ?: System.getenv(env)
val releaseStore = secret("storeFile", "AETHER_KEYSTORE_FILE")

// Firebase remote DJ control (docs/firebase-dj.md): values live outside git, in
// firebase.properties (ignored) or FIREBASE_* environment variables, exactly like the
// release keystore above. Without them the Firebase fields below are empty strings
// and the DJ listener stays off, so CI builds without any Firebase config.
val firebaseProps = Properties().apply {
    rootProject.file("firebase.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun firebaseSecret(key: String, env: String): String? =
    firebaseProps.getProperty(key)?.takeIf { it.isNotBlank() } ?: System.getenv(env)
fun firebaseLiteral(key: String, env: String): String = "\"" +
    (firebaseSecret(key, env) ?: "").replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r") + "\""

// A release build installed beside the phone's own: -Paether.applicationIdSuffix=.rc. Testing one
// then needs no uninstall, which would wipe the listener's data.
val sideBySide = providers.gradleProperty("aether.applicationIdSuffix").orNull

android {
    namespace = "app.aether"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.aether"
        minSdk = 29
        targetSdk = 36
        // major * 1,000,000 + minor * 1,000 + patch, so it only ever rises.
        versionCode = 3_014_002
        versionName = "3.14.2"
        // Firebase config, when supplied (see firebaseSecret above). Empty = Firebase DJ off.
        buildConfigField("String", "FIREBASE_API_KEY", firebaseLiteral("apiKey", "FIREBASE_API_KEY"))
        buildConfigField("String", "FIREBASE_APP_ID", firebaseLiteral("appId", "FIREBASE_APP_ID"))
        buildConfigField("String", "FIREBASE_DATABASE_URL", firebaseLiteral("databaseUrl", "FIREBASE_DATABASE_URL"))
        buildConfigField("String", "FIREBASE_PROJECT_ID", firebaseLiteral("projectId", "FIREBASE_PROJECT_ID"))
        // The TV's receiver: AETHER's own (site/cast/, once registered with Google Cast and its id
        // given here as -Paether.castReceiverId=XXXXXXXX or in gradle.properties), or Google's standard
        // one, which plays the music on its own plain screen. docs/cast.md says how.
        resValue("string", "aether_cast_receiver", providers.gradleProperty("aether.castReceiverId").orNull ?: "CC1AD845")
    }
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = secret("storePassword", "AETHER_KEYSTORE_PASSWORD")
                keyAlias = secret("keyAlias", "AETHER_KEY_ALIAS")
                keyPassword = secret("keyPassword", "AETHER_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // Not debuggable by default, as in PODIUM: ART compiles it, so shaders and scrolling run
            // as they will for listeners. For a debugger: -Paether.debuggable=true
            isDebuggable = providers.gradleProperty("aether.debuggable").orNull == "true"
        }
        release {
            // Not shrunk: what's released is the same code that's tested on the phone every day, and
            // nothing can go missing that only reflection asks for. The libraries' baseline profiles
            // are still installed (profileinstaller), so the first run is already compiled.
            sideBySide?.let { applicationIdSuffix = it }
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        resValues = true
        buildConfig = true
    }

}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:lyrics"))
    implementation(project(":core:transfer"))
    implementation(project(":player"))
    implementation(project(":sources:youtube"))
    implementation(project(":sources:local"))
    implementation(project(":sources:addon"))
    implementation(project(":sources:apple"))
    implementation(project(":sources:canvas"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.coil.compose)
    // The welcome's water: a short looping clip played muted into a TextureView.
    implementation(libs.media3.exoplayer)
    // An artist's short film: HLS, video only, kept in a cache of its own.
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource)
    implementation(libs.media3.database)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    // Firebase remote DJ control (docs/firebase-dj.md): Realtime Database command
    // channel + anonymous auth for the locked database rules. Inactive without config.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.database.ktx)
    implementation(libs.firebase.auth.ktx)

    // The releases GitHub lists, for AETHER's own updates.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.profileinstaller)

    // Verse's line model and the offline albums (./gradlew :app:testDebugUnitTest).
    testImplementation("org.json:json:20240303")
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
}
