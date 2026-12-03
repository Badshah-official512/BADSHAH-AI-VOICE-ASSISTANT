package dev.pages.badshah222ai

import dev.pages.badshah222ai.core.AutomationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automation System registry counts (AUTOMATION-SYSTEM-DESIGN.md §2.8,
 * §13.4). Pure JVM — the registry is pure data, no Android framework.
 *
 * Binding: the launch catalogue is 24 Official / 21 Unofficial
 * (53% official). A future registry edit that silently breaks the
 * majority must fail here, not on Boss's phone. Provisional actions
 * (FB/YT/TikTok comments, TikTok follow, FB Page post) are NOT in
 * the launch registry — they stay Custom-only until phone-test proof.
 */
class AutomationRegistryTest {

    @Test
    fun launchCatalogueIsTwentyFourOfficialTwentyOneUnofficial() {
        // §2.2a built-ins: 25 actions — 4 Official + 21 Unofficial.
        assertEquals(25, AutomationRegistry.BUILT_IN_ACTIONS.size)
        assertEquals(4, AutomationRegistry.BUILT_IN_ACTIONS.count { it.official })
        assertEquals(21, AutomationRegistry.BUILT_IN_ACTIONS.count { !it.official })
        // §2.2c official system actions: 20, all Official.
        assertEquals(20, AutomationRegistry.SYSTEM_ACTIONS.size)
        // Launch totals: 24 Official / 21 Unofficial — official majority.
        val (official, unofficial) = AutomationRegistry.launchCounts()
        assertEquals(24, official)
        assertEquals(21, unofficial)
        assertTrue("official must be the majority at launch", official > unofficial)
        assertEquals(45, official + unofficial)
    }

    @Test
    fun mixSummaryIsComputedLiveAndClaimsMajority() {
        assertEquals(
            "Mostly official — 24 Official, 21 Unofficial (Accessibility)",
            AutomationRegistry.mixSummary(),
        )
    }

    @Test
    fun provisionalActionsAreNotBuiltIns() {
        val ids = AutomationRegistry.BUILT_IN_ACTIONS.map { it.id }.toSet()
        for (provisional in listOf("reply_to_comment", "post_to_page", "comment", "follow_creator")) {
            assertFalse("provisional action shipped as built-in: $provisional", provisional in ids)
        }
    }

    @Test
    fun builtInActionsAreUniquePerApp() {
        val keys = AutomationRegistry.BUILT_IN_ACTIONS.map { it.appId to it.id }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun labelsAreExactlyOfficialOrUnofficialAccessibility() {
        assertEquals("Official", AutomationRegistry.labelFor(true))
        assertEquals("Unofficial (Accessibility)", AutomationRegistry.labelFor(false))
    }

    @Test
    fun registryHasEveryNamedApp() {
        for (appId in listOf(
            "whatsapp", "whatsapp_business", "facebook", "youtube",
            "instagram", "tiktok", "messenger", "telegram", "chrome",
        )) {
            assertTrue("registry is missing app: $appId", AutomationRegistry.findApp(appId) != null)
        }
        assertEquals(listOf("com.whatsapp.w4b"), AutomationRegistry.findApp("whatsapp_business")!!.packages)
        assertEquals(listOf("com.android.chrome"), AutomationRegistry.findApp("chrome")!!.packages)
        // WhatsApp Business shares WhatsApp's actions (counted once).
        assertEquals(
            AutomationRegistry.findApp("whatsapp")!!.actions.map { it.id },
            AutomationRegistry.findApp("whatsapp_business")!!.actions.map { it.id },
        )
    }

    @Test
    fun paymentLabelsCoverCheckout() {
        for (label in listOf("pay now", "place order", "confirm payment", "checkout", "complete purchase")) {
            assertTrue("missing payment label: $label", label in AutomationRegistry.PAYMENT_LABELS)
        }
    }

    @Test
    fun chromeUrlNormalisation() {
        assertEquals("https://dawn.com", AutomationRegistry.toChromeUrl("dawn.com"))
        assertEquals("https://example.com/a", AutomationRegistry.toChromeUrl("https://example.com/a"))
        assertTrue(AutomationRegistry.toChromeUrl("best phones 2026").startsWith("https://www.google.com/search?q="))
        assertEquals("dawn", AutomationRegistry.hostWords("dawn.com"))
    }

    @Test
    fun whatsappBusinessActionsResolveViaWhatsappFallback() {
        // F7 regression: findAction("whatsapp_business", …) used to return
        // null (no entry has that appId), so Business actions were
        // unreachable from the engine although the screen listed them.
        // The fallback shares WhatsApp's entries; the counted total stays 25.
        assertEquals("send_message", AutomationRegistry.findAction("whatsapp_business", "send_message")?.id)
        assertEquals("open_chat", AutomationRegistry.findAction("whatsapp_business", "open_chat")?.id)
        assertEquals(25, AutomationRegistry.BUILT_IN_ACTIONS.size)
        assertTrue(AutomationRegistry.findAction("whatsapp_business", "no_such_action") == null)
        assertTrue(AutomationRegistry.findAction("no_such_app", "send_message") == null)
    }

    @Test
    fun bulkRequestsAreDetected() {
        // F4: bulk is judged on the action intent (contact / query /
        // action) only — the message/post body is never scanned, so the
        // function no longer takes a message argument at all.
        assertTrue(AutomationRegistry.isBulkRequest("all my contacts", ""))
        assertTrue(AutomationRegistry.isBulkRequest("", "like all posts"))
        assertTrue(AutomationRegistry.isBulkRequest("", "message everyone"))
        assertTrue(AutomationRegistry.isBulkRequest("", "follow the first 5"))
        assertFalse(AutomationRegistry.isBulkRequest("Ali", "I will be late"))
        assertFalse(AutomationRegistry.isBulkRequest("", "funny cats"))
        // F4: "All items 20% off" is a legitimate text, not bulk intent —
        // the bare word "all" no longer triggers without a bulk object.
        assertFalse(AutomationRegistry.isBulkRequest("", "all items 20% off"))
        assertFalse(AutomationRegistry.isBulkRequest("", "all about cats"))
    }

    @Test
    fun bulkRefusalDoesNotFireOnReadOnlySearches() {
        // FIX-2 Gap 2: "top N" / "first N" / "mass" / "bulk" are ordinary
        // words inside a search query — a read-only search, site open,
        // page read or page scroll must never be refused as bulk.
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "search_web"))
        assertFalse(AutomationRegistry.isBulkRequest("", "mass effect gameplay", "search_web"))
        assertFalse(AutomationRegistry.isBulkRequest("", "first 5 chapters", "search_web"))
        assertFalse(AutomationRegistry.isBulkRequest("", "bulk buy deals", "search_web"))
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "search"))
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "search_and_play"))
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "search_and_watch"))
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "open_site"))
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "read_page"))
        assertFalse(AutomationRegistry.isBulkRequest("", "top 10 phones", "scroll_page"))
        // …but the same words on a mutating action are still refused —
        // the refusal is NOT weakened for like/follow/message/subscribe.
        assertTrue(AutomationRegistry.isBulkRequest("all my contacts", "", "send_message"))
        assertTrue(AutomationRegistry.isBulkRequest("", "like all posts", "like_top_post"))
        assertTrue(AutomationRegistry.isBulkRequest("", "message everyone", "send_message"))
        assertTrue(AutomationRegistry.isBulkRequest("", "follow the first 5", "follow_user"))
        assertTrue(AutomationRegistry.isBulkRequest("", "follow the first 5", "follow_page"))
        assertTrue(AutomationRegistry.isBulkRequest("", "top 10 channels", "subscribe_channel"))
    }

    @Test
    fun bankingKeywordsMatchTheAwarenessList() {
        for (kw in listOf(
            "bank", "finance", "wallet", "pay", "easypaisa", "jazzcash",
            "sadapay", "nayapay", "keenu", "banking",
        )) {
            assertTrue("missing banking keyword: $kw", kw in AutomationRegistry.BANKING_KEYWORDS)
        }
        assertTrue(AutomationRegistry.isBankingBlocked("com.example.jazzcash", "JazzCash", emptySet()))
        assertTrue(AutomationRegistry.isBankingBlocked("com.example.app", "My Bank", emptySet()))
        assertTrue(AutomationRegistry.isBankingBlocked("com.example.app", "Notes", setOf("com.example.app")))
        assertFalse(AutomationRegistry.isBankingBlocked("com.whatsapp", "WhatsApp", emptySet()))
    }
}
