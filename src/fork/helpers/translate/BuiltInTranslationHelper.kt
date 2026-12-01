package desu.inugram.helpers.translate

import android.os.SystemClock
import android.util.Log
import desu.inugram.InuConfig
import desu.inugram.core.translate.Cooldown
import desu.inugram.core.translate.TranslationChain
import desu.inugram.core.translate.TranslationEngine
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The translation services built into the app: Google and Microsoft without a key, or an AI
 * service of the user's own. None needs Telegram Premium or a plugin.
 */
object BuiltInTranslationHelper {
    const val GOOGLE = 0
    const val MICROSOFT = 1
    const val AI = 2

    private class Call {
        val futures: MutableList<Future<*>> = Collections.synchronizedList(mutableListOf())

        /** set once, by whichever of success, failure or cancel comes first */
        val finished = AtomicBoolean(false)

        fun cancelFutures() = synchronized(futures) { futures.forEach { it.cancel(true) } }
    }

    private val executor = Executors.newFixedThreadPool(4)
    private val calls = ConcurrentHashMap<Long, Call>()
    private val googleCooldown = Cooldown(60_000) { SystemClock.elapsedRealtime() }

    /** string resource naming the selected service */
    fun selectedName(): Int = when (InuConfig.TRANSLATION_ENGINE.value) {
        MICROSOFT -> R.string.InuTranslationProviderMicrosoft
        AI -> R.string.InuTranslationProviderAi
        else -> R.string.InuTranslationProviderGoogle
    }

    private fun selectedEngine(): TranslationEngine = when (InuConfig.TRANSLATION_ENGINE.value) {
        MICROSOFT -> MicrosoftEngine
        AI -> AiEngine(
            InuConfig.TRANSLATION_AI_URL.value,
            InuConfig.TRANSLATION_AI_KEY.value,
            InuConfig.TRANSLATION_AI_MODEL.value,
        )
        else -> GoogleEngine
    }

    private fun chain(cancelled: () -> Boolean): TranslationChain {
        val engine = selectedEngine()
        // only Google falls back: text for an AI service of the user's choosing goes nowhere else
        val fallback = MicrosoftEngine.takeIf { engine === GoogleEngine && InuConfig.TRANSLATION_MICROSOFT_FALLBACK.value }
        val attempts = if (engine is AiEngine) 2 else 3
        return TranslationChain(engine, fallback, googleCooldown, attempts, cancelled = cancelled)
    }

    fun translate(
        account: Int,
        token: Int,
        texts: List<TLRPC.TL_textWithEntities>,
        sourceLanguages: List<String?>,
        targetLanguage: String,
        callback: (List<TLRPC.TL_textWithEntities>?) -> Unit,
    ) {
        if (texts.isEmpty()) {
            callback(emptyList())
            return
        }

        val key = key(account, token)
        val call = Call()
        calls[key] = call
        val chain = chain { call.finished.get() }
        val results = arrayOfNulls<TLRPC.TL_textWithEntities>(texts.size)
        val remaining = AtomicInteger(texts.size)

        texts.forEachIndexed { index, source ->
            val future = executor.submit {
                try {
                    if (call.finished.get()) return@submit
                    val original = source.text.orEmpty()
                    val translated =
                        if (original.isBlank()) original
                        else chain.translate(original, sourceLanguages.getOrNull(index), targetLanguage)
                    results[index] = TLRPC.TL_textWithEntities().apply {
                        text = translated
                        // Source entity offsets are invalid after translation.
                        entities = ArrayList()
                    }
                    if (remaining.decrementAndGet() == 0 && call.finished.compareAndSet(false, true)) {
                        calls.remove(key, call)
                        callback(results.map { it ?: TLRPC.TL_textWithEntities() })
                    }
                } catch (error: Exception) {
                    if (!call.finished.compareAndSet(false, true)) return@submit
                    calls.remove(key, call)
                    call.cancelFutures()
                    Log.d("InuTranslate", "translation failed", error)
                    callback(null)
                }
            }
            call.futures.add(future)
            if (call.finished.get()) future.cancel(true)
        }
    }

    fun cancel(account: Int, token: Int): Boolean {
        val call = calls.remove(key(account, token)) ?: return false
        // a request already on the wire cannot be interrupted, this keeps its answer from being delivered
        call.finished.set(true)
        call.cancelFutures()
        return true
    }

    /**
     * One request to the selected service alone, so that its own failure shows.
     * [callback] runs on the UI thread with the translation or the error, and the time it took.
     */
    fun test(text: String, targetLanguage: String, callback: (Result<String>, Long) -> Unit) {
        val engine = selectedEngine()
        executor.execute {
            val started = SystemClock.elapsedRealtime()
            val result = runCatching { engine.translate(text, "en", targetLanguage) }
            val elapsed = SystemClock.elapsedRealtime() - started
            AndroidUtilities.runOnUIThread { callback(result, elapsed) }
        }
    }

    private fun key(account: Int, token: Int) = (account.toLong() shl 32) or (token.toLong() and 0xffffffffL)
}
