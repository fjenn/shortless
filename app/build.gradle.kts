// shared/  the whole app: rules, settings, sessions and every screen (Kotlin, Compose Multiplatform)
// android/ a window around it
// ios/     a window around it, plus the WebKit side of the web view in Swift
plugins {
    id("com.android.application") version "9.3.1" apply false
    id("com.android.kotlin.multiplatform.library") version "9.3.1" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
    id("org.jetbrains.compose") version "1.13.0" apply false
}
