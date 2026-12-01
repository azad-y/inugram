package desu.inugram.core.translate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TranslationTest {
    private var now = 0L
    private val calls = mutableListOf<String>()
    private val cooldown = Cooldown(1000) { now }

    private fun engine(name: String, failures: Int = 0, retryable: Boolean = true): TranslationEngine {
        var left = failures
        return TranslationEngine { text, _, _ ->
            calls += name
            if (left > 0) {
                left--
                throw TranslationException("$name failed", retryable)
            }
            "$name:$text"
        }
    }

    private fun chain(primary: TranslationEngine, fallback: TranslationEngine?) =
        TranslationChain(primary, fallback, cooldown, sleep = {})

    @Test
    fun a_passing_failure_is_retried_when_there_is_no_fallback() {
        assertEquals("a:hi", chain(engine("a", failures = 2), null).translate("hi", null, "fa"))
        assertEquals(listOf("a", "a", "a"), calls)
    }

    @Test
    fun a_refusal_is_not_retried() {
        assertFailsWith<TranslationException> {
            chain(engine("a", failures = 1, retryable = false), null).translate("hi", null, "fa")
        }
        assertEquals(listOf("a"), calls)
    }

    @Test
    fun the_fallback_answers_for_a_failing_primary_and_goes_first_for_a_while() {
        val chain = chain(engine("a", failures = 1), engine("b"))
        assertEquals("b:one", chain.translate("one", null, "fa"))
        assertEquals("b:two", chain.translate("two", null, "fa"))
        assertEquals(listOf("a", "b", "b"), calls)
        now = 1000
        assertEquals("a:three", chain.translate("three", null, "fa"))
    }

    @Test
    fun the_primary_is_still_tried_when_the_preferred_fallback_fails() {
        cooldown.start()
        assertEquals("a:hi", chain(engine("a"), engine("b", failures = 5)).translate("hi", null, "fa"))
        assertEquals(listOf("b", "b", "a"), calls)
    }

    @Test
    fun a_text_no_service_translates_fails() {
        val error = assertFailsWith<TranslationException> {
            chain(engine("a", failures = 5), engine("b", failures = 5)).translate("hi", null, "fa")
        }
        assertEquals("a failed", error.message)
        assertEquals(listOf("a", "b", "b"), calls)
    }

    @Test
    fun nothing_more_is_sent_once_the_caller_gives_up() {
        var cancelled = false
        val failing = TranslationEngine { _, _, _ ->
            cancelled = true
            throw TranslationException("timed out", retryable = true)
        }
        val chain = TranslationChain(failing, engine("b"), cooldown, sleep = {}, cancelled = { cancelled })
        assertFailsWith<InterruptedException> { chain.translate("hi", null, "fa") }
        assertEquals(emptyList<String>(), calls)
        assertEquals(false, cooldown.isActive)
    }

    @Test
    fun language_codes_are_spelled_as_microsoft_spells_them() {
        assertEquals("zh-Hans", TranslationFormats.microsoftLanguage("zh"))
        assertEquals("zh-Hant", TranslationFormats.microsoftLanguage("zh-TW"))
        assertEquals("nb", TranslationFormats.microsoftLanguage("no"))
        assertEquals("en", TranslationFormats.microsoftLanguage("en_US"))
        assertNull(TranslationFormats.microsoftLanguage("und"))
        assertNull(TranslationFormats.microsoftLanguage(null))
    }

    @Test
    fun only_an_https_address_becomes_an_endpoint() {
        assertEquals("https://a.example/v1/chat/completions", TranslationFormats.chatCompletionsUrl(" https://a.example/v1/ "))
        assertEquals("https://a.example/v1/chat/completions", TranslationFormats.chatCompletionsUrl("https://a.example/v1/chat/completions"))
        assertNull(TranslationFormats.chatCompletionsUrl("http://a.example/v1"))
        assertNull(TranslationFormats.chatCompletionsUrl("a.example/v1"))
        assertNull(TranslationFormats.chatCompletionsUrl("https://user@a.example/v1"))
        assertNull(TranslationFormats.chatCompletionsUrl(""))
    }

    @Test
    fun a_model_reply_loses_its_reasoning_and_keeps_the_spacing_of_the_source() {
        assertEquals(" سلام\n", TranslationFormats.cleanModelReply(" hello\n", "<think>hm</think>\n\nسلام"))
        assertEquals("", TranslationFormats.cleanModelReply("hello", "<think>hm</think>"))
    }
}
