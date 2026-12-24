import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

kotlin {
    android {
        namespace = "tech.opena.sanscroll.shared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 28
        androidResources { enable = true }
        withHostTest {}
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.compose.runtime:runtime:1.13.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
            implementation("org.jetbrains.compose.ui:ui:1.13.0")
            implementation("org.jetbrains.compose.ui:ui-backhandler:1.13.0")
            implementation("org.jetbrains.compose.material3:material3:1.13.0")
            implementation("org.jetbrains.compose.components:components-resources:1.13.0")
            implementation("org.jetbrains.androidx.navigation:navigation-compose:2.10.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.13.0")
            implementation("androidx.webkit:webkit:1.15.0")
            implementation("androidx.browser:browser:1.9.0")
            implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")
            implementation("androidx.camera:camera-camera2:1.7.0")
            implementation("androidx.camera:camera-lifecycle:1.7.0")
            implementation("androidx.camera:camera-video:1.7.0")
            implementation("androidx.camera:camera-view:1.7.0")
            // Videos from the library: turned upright and into H.264 on the phone.
            implementation("androidx.media3:media3-transformer:1.9.1")
            implementation("androidx.media3:media3-effect:1.9.1")
            // Ed25519 for signed rule updates; the platform only has it from Android 13 on.
            implementation("com.google.crypto.tink:tink-android:1.18.0")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }
}

compose.resources { packageOfResClass = "tech.opena.sanscroll.res" }

// The rule tests read the real core/assets on both platforms.
val core = rootDir.resolve("../core/assets").canonicalPath
tasks.withType<Test>().configureEach { environment("CORE", core) }
tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    environment("SIMCTL_CHILD_CORE", core)
    rootDir.resolve("ios/.sim-ui-udid").takeIf { it.exists() }?.let { device.set(it.readText().trim()); standalone.set(false) }
}
