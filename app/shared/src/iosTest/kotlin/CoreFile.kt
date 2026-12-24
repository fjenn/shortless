package tech.opena.sanscroll

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

@OptIn(ExperimentalForeignApi::class)
internal actual fun coreFile(name: String): String =
    NSString.stringWithContentsOfFile("${NSProcessInfo.processInfo.environment["CORE"]}/$name", NSUTF8StringEncoding, null)!!
