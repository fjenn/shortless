package tech.opena.sanscroll

import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

internal class MemoryStore : Prefs {
    val values = mutableMapOf<String, Any>()
    override fun getBoolean(key: String, default: Boolean) = values[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun getInt(key: String, default: Int) = values[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { values[key] = value }
    override fun getString(key: String) = values[key] as? String
    override fun putString(key: String, value: String) { values[key] = value }
}

/** The text of a file in core/assets. */
internal expect fun coreFile(name: String): String

/** The rule logic, run against the real shared core/assets/Rules.json. */
class RulesTest {
    private val book = RuleBook.parse(coreFile("Rules.json"))
    private val settings = AppSettings(MemoryStore())
    private val instagram = book.platform("instagram")!!
    private val youtube = book.platform("youtube")!!
    private val tiktok = book.platform("tiktok")!!

    private fun rules(platform: Platform) = ActiveRules(platform, settings)
    private fun set(platform: Platform, id: String, on: Boolean) =
        settings.setEnabled(on, platform.features.first { it.id == id }, platform)
    private fun ActiveRules.blocks(url: String, from: String? = null) = isBlocked(SiteUrl(url), from?.let(::SiteUrl))
    private fun ActiveRules.redirects(url: String) = redirect(SiteUrl(url))

    @Test
    fun `url parts match what the page sees in location`() {
        val url = SiteUrl("https://User@WWW.Instagram.com:443/reels/abc/?igsh=1|2#frag")
        assertEquals("https", url.scheme)
        assertEquals("www.instagram.com", url.host)
        assertEquals("/reels/abc/?igsh=1|2", url.target)
        assertEquals("/", SiteUrl("https://m.youtube.com").target)
        assertEquals("/", SiteUrl("https://m.youtube.com/?").target)
        assertEquals("intent", SiteUrl("intent://reel/1#Intent;package=com.instagram.android;end").scheme)
        assertEquals("instagram", SiteUrl("instagram://user?username=a").scheme)
        assertEquals("evil.com", SiteUrl("https://evil.com\\@youtube.com/").host)
    }

    @Test
    fun `wrapped links say where they really go`() {
        val x = book.platform("x")!!
        val facebook = book.platform("facebook")!!
        fun Platform.real(url: String) = unwrap(SiteUrl(url))
        assertEquals("https://example.com/a?b=c d&e=é", instagram.real("https://l.instagram.com/?u=https%3A%2F%2Fexample.com%2Fa%3Fb%3Dc+d%26e%3D%C3%A9&e=AT0"))
        assertEquals("https://example.com/", facebook.real("https://lm.facebook.com/l.php?h=x&u=https%3A%2F%2Fexample.com%2F"))
        assertEquals("https://example.com/", facebook.real("https://m.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F"))
        assertEquals("https://example.com/", youtube.real("https://m.youtube.com/redirect?event=x&q=https%3A%2F%2Fexample.com%2F"))
        // Nothing to unwrap, no address, a broken one, or one that isn't a website.
        assertNull(youtube.real("https://m.youtube.com/watch?v=a&q=https%3A%2F%2Fexample.com"))
        for (bad in listOf("", "?u=", "?u=%zz", "?u=javascript%3Aalert(1)", "?u=%2Freels%2F", "?u=%E0%80")) assertNull(instagram.real("https://l.instagram.com/$bad"))
        // X's say it only by loading.
        assertNull(x.real("https://t.co/abc"))
        assertTrue(x.isLinkWrapper(SiteUrl("https://t.co/abc")))
        assertFalse(x.isLinkWrapper(SiteUrl("https://x.com/abc")))
        assertFalse(x.isLinkWrapper(SiteUrl("https://not-t.co/abc")))
    }

    @Test
    fun `in-app hosts match the domain and its subdomains only`() {
        assertTrue(youtube.keepsInApp(SiteUrl("https://m.youtube.com/watch?v=a")))
        assertTrue(youtube.keepsInApp(SiteUrl("https://accounts.google.com/ServiceLogin")))
        assertTrue(youtube.keepsInApp(SiteUrl("https://accounts.google.com.ar/accounts/SetSID")))
        assertTrue(youtube.keepsInApp(SiteUrl("https://accounts.google.nl/accounts/SetSID")))
        assertFalse(youtube.keepsInApp(SiteUrl("https://accounts.google.com.evil.com/")))
        assertFalse(youtube.keepsInApp(SiteUrl("https://accounts.google.evil.com/")))
        assertFalse(youtube.keepsInApp(SiteUrl("https://notyoutube.com/")))
        assertFalse(youtube.keepsInApp(SiteUrl("https://youtube.com.evil.com/")))
    }

    @Test
    fun `instagram blocks reel pages and keeps the rest`() {
        val rules = rules(instagram)
        assertTrue(rules.blocks("https://www.instagram.com/reels/"))
        assertTrue(rules.blocks("https://www.instagram.com/reel/ABC/?igsh=1"))
        assertTrue(rules.blocks("https://www.instagram.com/someone/reels/"))
        assertFalse(rules.blocks("https://www.instagram.com/direct/inbox/"))
        assertFalse(rules.blocks("https://www.instagram.com/p/ABC/"))
        assertFalse(rules.blocks("https://www.instagram.com/stories/someone/1/"))
    }

    @Test
    fun `a reel opens from a DM only while that option is on`() {
        val reel = "https://www.instagram.com/reel/ABC/"
        val inbox = "https://www.instagram.com/direct/t/1/"
        assertFalse(rules(instagram).blocks(reel, from = inbox))
        assertTrue(rules(instagram).blocks(reel, from = "https://www.instagram.com/"))
        assertTrue(rules(instagram).blocks("https://www.instagram.com/reels/audio/1/", from = inbox))
        set(instagram, "reelsInDMs", false)
        assertTrue(rules(instagram).blocks(reel, from = inbox))
    }

    @Test
    fun `filters leave sign-in hosts alone`() {
        set(instagram, "dmsOnly", true)
        set(tiktok, "inboxOnly", true)
        assertFalse(rules(instagram).blocks("https://www.facebook.com/login.php?next=x"))
        assertFalse(rules(tiktok).blocks("https://accounts.google.com/o/oauth2/v2/auth?x=1"))
        assertNull(rules(youtube).redirects("https://accounts.google.com/"))
        assertFalse(youtube.keepsInApp(SiteUrl("https://sites.google.com/view/login")))
        assertTrue(Popup.isSignIn("https://accounts.google.com/o/oauth2/auth"))
        assertTrue(Popup.isSignIn("https://accounts.google.com.ar/x"))
        assertFalse(Popup.isSignIn("https://accounts.google.evil.com/"))
    }

    @Test
    fun `a redirect that matches its own result is ignored`() {
        val loop = youtube.copy(redirects = listOf(Redirect("^/a(.*)\$", "/ab\$1"), Redirect("^/b\$", "/\$7")))
        assertNull(rules(loop).redirects("https://m.youtube.com/a"))
        assertNull(rules(loop).redirects("https://m.youtube.com/b"))
    }

    @Test
    fun `a child filter is off while its parent is off`() {
        set(instagram, "reels", false)
        val rules = rules(instagram)
        assertFalse(rules.blocks("https://www.instagram.com/reels/"))
        assertTrue(rules.config.exceptions.isEmpty())
        assertFalse(rules.config.hideSelectors.any { "/reel/']" in it && " article:has" in it })
    }

    @Test
    fun `redirects match the path plus query`() {
        val ig = rules(instagram)
        assertEquals("https://www.instagram.com/?variant=following", ig.redirects("https://www.instagram.com/"))
        assertNull(ig.redirects("https://www.instagram.com/?variant=following"))

        val yt = rules(youtube)
        assertNull(yt.redirects("https://m.youtube.com/?app=m"))
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            yt.redirects("https://m.youtube.com/shorts/dQw4w9WgXcQ?feature=share"),
        )
        assertNull(yt.redirects("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(yt.blocks("https://m.youtube.com/@someone/shorts"))
    }

    @Test
    fun `the last active feature with a home path wins`() {
        assertEquals("https://www.instagram.com/?variant=following", rules(instagram).homeUrl)
        assertEquals("https://m.youtube.com/", rules(youtube).homeUrl)
        set(youtube, "mainFeed", true)
        assertEquals("https://m.youtube.com/feed/subscriptions", rules(youtube).homeUrl)
        assertEquals("https://m.youtube.com/feed/subscriptions", rules(youtube).redirects("https://m.youtube.com/?app=m"))
        set(instagram, "dmsOnly", true)
        assertEquals("https://www.instagram.com/direct/inbox/", rules(instagram).homeUrl)
        assertTrue(rules(instagram).blocks("https://www.instagram.com/someone/"))
        assertEquals("https://www.instagram.com/accounts/login/", rules(instagram).loginUrl)
    }

    @Test
    fun `desktop site follows the feature`() {
        assertFalse(rules(tiktok).desktopSite)
        set(tiktok, "inboxOnly", true)
        assertTrue(rules(tiktok).desktopSite)
    }

    @Test
    fun `the page config carries every key Blocker reads exactly as written in Rules json`() {
        val raw = Json.parseToJsonElement(coreFile("Rules.json"))
            .jsonObject.getValue("platforms").jsonArray.map { it.jsonObject }
        for (platform in book.platforms) {
            val source = raw.first { it.getValue("id").toString() == "\"${platform.id}\"" }
            val config = Json.parseToJsonElement(rules(platform).configJson).jsonObject
            val read = Regex("""\bcfg\.(\w+)""").findAll(coreFile("Blocker.js"))
                .map { it.groupValues[1] }.toSet()
            assertTrue(config.keys.containsAll(read), "missing ${read - config.keys}")
            assertEquals(source["feedEnd"] ?: "null", config.getValue("feedEnd").let { if (it.toString() == "null") "null" else it })
            assertEquals(source["cleanupCSS"].toString().take(20), config["cleanupCSS"].toString().take(20))
        }
        assertEquals(2, rules(youtube).config.pageCard!!.links.size)
        assertEquals(".topbar-button-search-button", rules(youtube).config.pageCard!!.links[1].press)
        assertEquals(listOf("^/", "^/home"), rules(book.platform("x")!!).config.press.map { it.path })
        assertEquals(12, rules(instagram).config.feedEnd!!.maxHiddenRun)
    }

    @Test
    fun `nothing in the rules hides ads`() {
        val ad = Regex("""\bad[-_]|ads?-slot|promoted|sponsor""", RegexOption.IGNORE_CASE)
        for (platform in book.platforms) {
            for (f in platform.features) settings.setEnabled(true, f, platform)
            val config = rules(platform).config
            assertEquals(emptyList<String>(), (config.hideSelectors + config.cleanupCSS).filter(ad::containsMatchIn))
            assertEquals(emptyList<TextRule>(), config.hideIfText.filter { ad.containsMatchIn(it.text) })
        }
    }

    @Test
    fun `custom rules skip comments and broken patterns`() {
        settings.setCustomText("article.x\n\n// note\n  main  ", CustomKind.HIDE, instagram)
        settings.setCustomText("^/explore/\n(", CustomKind.BLOCK, instagram)
        val rules = rules(instagram)
        assertTrue(rules.config.hideSelectors.containsAll(listOf("article.x", "main")))
        assertFalse("(" in rules.config.blockPaths)
        assertTrue(rules.blocks("https://www.instagram.com/explore/"))
        assertEquals(4, settings.customRuleCount(instagram))
    }

    @Test
    fun `a session is only rebuilt when its own rules changed`() {
        val ig = rules(instagram).key
        val yt = rules(youtube).key
        set(youtube, "comments", true)
        assertEquals(ig, rules(instagram).key)
        assertNotEquals(yt, rules(youtube).key)
    }

    @Test
    fun `home shows the default apps until you choose`() {
        assertEquals(listOf("instagram", "youtube"), settings.shownPlatforms(book.platforms).map { it.id })
        settings.setShown(true, tiktok)
        settings.setShown(false, instagram)
        assertEquals(listOf("youtube", "tiktok"), settings.shownPlatforms(book.platforms).map { it.id })
    }

    @Test
    fun `usage splits at midnight and survives a restart and formats short`() {
        val store = MemoryStore()
        val zone = TimeZone.of("America/Argentina/Buenos_Aires")
        var now = LocalDateTime(2026, 12, 17, 23, 50).toInstant(zone)
        val usage = UsageStore(store, { zone }) { now }
        usage.start(instagram)
        now += 25.minutes
        usage.start(youtube)
        now += 5.minutes
        usage.stop()
        usage.stop()

        val reopened = UsageStore(store, { zone }) { now }
        assertEquals(600.0, reopened.seconds(instagram, LocalDate(2026, 12, 17)), 0.01)
        assertEquals(900.0, reopened.seconds(instagram), 0.01)
        assertEquals(1200.0, reopened.total(), 0.01)
        assertEquals(listOf("0m", "59m", "1h 0m", "2h 5m"), listOf(59.0, 3599.0, 3600.0, 7505.0).map(UsageStore::format))
    }

    @Test
    fun edgeColours() {
        assertEquals(0xFFFFFF, parseRgb("\"rgb(255, 255, 255)\""))
        assertEquals(-1, parseRgb("rgba(0, 0, 0, 0)"))
        assertEquals(-1, parseRgb(null))
        assertEquals(true, isNear(0xEAEAE9, 0xFFFFFF))
        assertEquals(false, isNear(0x999999, 0xFFFFFF))
    }

    @Test
    fun `apps keep your order and their place after an undo`() {
        val settings = AppSettings(MemoryStore())
        val all = book.platforms
        all.forEach { settings.setShown(it.id in listOf("instagram", "youtube", "x", "reddit"), it) }
        fun ids() = settings.shownPlatforms(all).joinToString(" ") { it.id }
        assertEquals("instagram youtube x reddit", ids())
        settings.move(book.platform("reddit")!!, 0, all)
        assertEquals("reddit instagram youtube x", ids())
        val instagram = book.platform("instagram")!!
        settings.setShown(false, instagram)
        settings.setShown(true, instagram)
        assertEquals("reddit instagram youtube x", ids())
        settings.setShown(false, instagram)
        settings.move(book.platform("x")!!, 0, all)
        settings.add(instagram, all)
        assertEquals("x reddit youtube instagram", ids())
        settings.move(instagram, 9, all)
        settings.move(book.platform("x")!!, -1, all)
        assertEquals("x reddit youtube instagram", ids())
    }

    @Test
    fun `a blocked page names its filter`() {
        val reddit = rules(book.platform("reddit")!!)
        assertEquals("No Popular, News or Explore", reddit.blockedBy("/r/popular/")?.title)
        assertEquals(null, reddit.blockedBy("/r/espresso/"))
    }

    @Test
    fun `unfinished apps are left out`() {
        assertEquals(listOf("instagram", "youtube", "facebook", "x", "snapchat"), book.released().platforms.map { it.id })
    }
}
