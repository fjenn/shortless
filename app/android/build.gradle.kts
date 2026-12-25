import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing material is never committed: keystore.properties next to the root build file.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "tech.opena.sanscroll"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "tech.opena.sanscroll"
        minSdk = 28
        targetSdk = 36
        versionCode = 19
        versionName = "1.1"
    }
    signingConfigs {
        create("release") {
            signing.getProperty("storeFile")?.let {
                storeFile = rootProject.file(it)
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
        }
        // -PsideBySide: next to a signed-in install, to check a build without touching it.
        if (project.hasProperty("sideBySide")) configureEach { applicationIdSuffix = ".check" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Rules.json and Blocker.js come straight from the core; never copy them here.
    sourceSets["main"].assets.srcDir("../../core/assets")
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.13.0")
}
