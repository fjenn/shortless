package tech.opena.sanscroll

import java.io.File

internal actual fun coreFile(name: String): String = File(System.getenv("CORE"), name).readText()
