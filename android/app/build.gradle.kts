import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Release signing is optional. Put the values in android/signing.properties or in the
// environment; without them `assembleRelease` produces an unsigned APK and
// `assembleDebug` (the one you normally want for sideloading) is unaffected.
val signingProps = Properties()
rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use { signingProps.load(it) }
fun signingProp(key: String, envVar: String): String? =
    signingProps.getProperty(key) ?: providers.environmentVariable(envVar).orNull

val releaseKeystore = signingProp("storeFile", "VSCODROID_KEYSTORE_FILE")

android {
    namespace = "com.vscodroid"
    compileSdk = 37

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = signingProp("storePassword", "VSCODROID_KEYSTORE_PASSWORD")
                keyAlias = signingProp("keyAlias", "VSCODROID_KEY_ALIAS") ?: "vscodroid"
                keyPassword = signingProp("keyPassword", "VSCODROID_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        // A different id from the upstream VSCodroid app, so both can be installed side by side.
        applicationId = "com.vscodroid.chroot"
        minSdk = 29
        @Suppress("OldTargetApi")
        targetSdk = 36
        versionCode = 1
        versionName = "2.0.0-chroot"
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    lint {
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.google.material)
    // The extra key row pages through a ViewPager2.
    implementation(libs.androidx.viewpager2)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
}
