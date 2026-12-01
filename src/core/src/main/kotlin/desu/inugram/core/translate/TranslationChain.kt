package desu.inugram.core.translate

import java.io.IOException

/** [retryable] marks a failure of the service or the road to it, which another try may not meet */
class TranslationException(message: String, val retryable: Boolean, val status: Int = 0) : IOException(message)

fun interface TranslationEngine {
    fun translate(text: String, source: String?, target: String): String
}

/** Remembers that the primary service just failed, so the next texts do not wait for it again */
class Cooldown(private val durationMs: Long, private val clock: () -> Long) {
    @Volatile
    private var until = 0L

    val isActive: Boolean get() = clock() < until

    fun start() {
        until = clock() + durationMs
    }

    fun clear() {
        until = 0L
    }
}

/**
 * Tries [primary], and [fallback] where it fails. Without a fallback the primary is retried
 * [attempts] times. Once [cancelled], no further request is made: an [InterruptedException] ends the chain.
 */
class TranslationChain(
    private val primary: TranslationEngine,
    private val fallback: TranslationEngine?,
    private val cooldown: Cooldown,
    private val attempts: Int = 3,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val cancelled: () -> Boolean = { false },
) {
    fun translate(text: String, source: String?, target: String): String {
        val fallback = fallback ?: return retrying(primary, attempts, text, source, target)
        val fallbackFirst = cooldown.isActive
        val first = if (fallbackFirst) fallback else primary
        val second = if (fallbackFirst) primary else fallback
        val firstError = try {
            val result = retrying(first, if (fallbackFirst) FALLBACK_ATTEMPTS else 1, text, source, target)
            if (!fallbackFirst) cooldown.clear()
            return result
        } catch (error: TranslationException) {
            // a request the caller gave up on says nothing about the service
            if (!fallbackFirst && error.retryable && !cancelled()) cooldown.start()
            error
        }
        return try {
            val result = retrying(second, if (fallbackFirst) 1 else FALLBACK_ATTEMPTS, text, source, target)
            if (fallbackFirst) cooldown.clear()
            result
        } catch (error: TranslationException) {
            firstError.addSuppressed(error)
            throw firstError
        }
    }

    private fun retrying(engine: TranslationEngine, attempts: Int, text: String, source: String?, target: String): String {
        var attempt = 1
        while (true) {
            if (cancelled()) throw InterruptedException()
            try {
                return engine.translate(text, source, target)
            } catch (error: TranslationException) {
                if (!error.retryable || attempt >= attempts) throw error
            }
            sleep(RETRY_DELAY_MS * attempt * attempt)
            attempt++
        }
    }

    private companion object {
        const val FALLBACK_ATTEMPTS = 2
        const val RETRY_DELAY_MS = 700L
    }
}
