package tech.opena.sanscroll

import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking

class UseCountTest {
    private val store = MemoryStore()
    private val settings = AppSettings(store)
    private val sent = mutableListOf<Pair<String, String>>()
    private var online = true
    private var time = Instant.parse("2026-12-25T10:00:00Z")

    private fun count(debug: Boolean = false) {
        val rest = Proxy.newProxyInstance(Os::class.java.classLoader, arrayOf(Os::class.java)) { _, _, _ -> null } as Os
        val os = object : Os by rest {
            override val debug = debug
            override val prefs = store
            override val name = "android"
            override val version = "1.1"
            override fun debugOption(name: String): String? = null
            override suspend fun post(url: String, json: String) = online.also { if (it) sent += url to json }
        }
        runBlocking { UseCount(os, settings) { time }.count() }
    }

    @Test
    fun `once a day with the same number and nothing else`() {
        settings.finishWelcome()
        count()
        time += 5.hours
        count()
        assertEquals(1, sent.size)
        time += 1.days
        count()
        assertEquals(2, sent.size)
        assertEquals(sent[0], sent[1])
        assertEquals("https://opena.tech/api/usage", sent[0].first)
        assertTrue(Regex("""\{"app":"shortless","edition":"$EDITION","os":"android","version":"1.1","id":"[0-9a-f-]{36}"}""").matches(sent[0].second), sent[0].second)
    }

    @Test
    fun `offline it tries again the same day`() {
        settings.finishWelcome()
        online = false
        count()
        online = true
        count()
        assertEquals(1, sent.size)
    }

    @Test
    fun `never before the first page is done when switched off or in a debug build`() {
        count()
        settings.finishWelcome()
        count(debug = true)
        settings.allowCount(false)
        count()
        assertEquals(0, sent.size)
        assertTrue("count.id" !in store.values)
        settings.allowCount(true)
        count()
        assertEquals(1, sent.size)
    }
}
