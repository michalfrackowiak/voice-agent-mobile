import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional machine-local release signing. Values live only in android/local.properties (gitignored),
// so a normal checkout still builds an unsigned release variant.
val releaseSigningProperties = Properties().apply {
    val localProperties = rootProject.file("local.properties")
    if (localProperties.isFile) localProperties.inputStream().use { load(it) }
}
fun releaseSigningProperty(name: String): String? =
    releaseSigningProperties.getProperty(name)?.trim()?.takeIf { it.isNotBlank() }

val releaseKeystore = releaseSigningProperty("voiceagent.release.keystore")
val releaseStorePassword = releaseSigningProperty("voiceagent.release.storePassword")
val releaseKeyAlias = releaseSigningProperty("voiceagent.release.keyAlias")
val releaseKeyPassword = releaseSigningProperty("voiceagent.release.keyPassword")
val releaseSigningValues = listOf(
    releaseKeystore,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
)
val presentReleaseSigningProperties = releaseSigningValues.count { !it.isNullOrBlank() }
val hasReleaseSigning = presentReleaseSigningProperties == releaseSigningValues.size

if (hasReleaseSigning) {
    val keystoreFile = rootProject.file(releaseKeystore!!)
    if (!keystoreFile.isFile) {
        throw GradleException("Release keystore not found: ${keystoreFile.absolutePath}")
    }
} else if (presentReleaseSigningProperties > 0) {
    logger.warn(
        "Release signing disabled: incomplete configuration " +
            "($presentReleaseSigningProperties of ${releaseSigningValues.size} voiceagent.release.* properties set). " +
            "Signing will be skipped and the release will be unsigned."
    )
}

android {
    namespace = "com.voiceagent.mobile"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "36.1.0"

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseKeystore!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    defaultConfig {
        applicationId = "com.voiceagent.mobile"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        getByName("release") {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Wireless ADB bootstrap: pairs with this phone's own adbd to launch the shell-UID audio server.
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("androidx.room:room-runtime:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Phase 6 admin panel (Jetpack Compose, all offline).
    val composeBom = platform("androidx.compose:compose-bom:2024.10.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
}
