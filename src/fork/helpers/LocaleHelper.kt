package desu.inugram.helpers

import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import desu.inugram.helpers.security.ParanoiaHelper

// resolves fork ("local-only") strings against the Telegram-selected locale instead of the
// system locale. builds candidate Locales from LocaleInfo (pluralLangCode/baseLangCode/shortName,
// to cover official + third-party packs) and picks the first whose value differs from values/.
object LocaleHelper {
    @Volatile
    private var cachedKey: String? = null
    private var cachedDefault: Resources? = null
    private var cachedCandidates: List<Resources> = emptyList()
    private val resNames = ConcurrentHashMap<Int, String>()

    @JvmStatic
    fun isLocalOnlyString(key: String?): Boolean {
        if (key == null) return false
        return key.startsWith("Inu") ||
            key == "AppName" ||
            key == "AppNameBeta" ||
            key == "AppUpdate" ||
            key == "AppUpdateBeta"
    }

    // stock keys added in a stock release before Telegram's own language packs have them. the fork's
    // values-<lang> entry is used only when one exists for the selected language, so every other
    // language keeps showing Telegram's pack
    // release builds may shorten resource entry names, so lookups by res id must work without the name
    private val stockSupplementIds: Set<Int> by lazy {
        setOf(
            R.string.SpeechToTextTitle,
            R.string.SpeechToTextSettingsSubtitle,
            R.string.SpeechToTextDictationRowSubtitle,
            R.string.SpeechToTextTranscriptionHeader,
            R.string.SpeechToTextTranscriptionOnDevice,
            R.string.SpeechToTextTranscriptionCloud,
            R.string.SpeechToTextTranscriptionInfo,
            R.string.SpeechToTextTranscriptionCloudPremium,
            R.string.SpeechToTextSettings,
            R.string.SpeechToTextAutoDetect,
            R.string.SpeechToTextInformerDictationText,
            R.string.SpeechToTextInformerCaptionsText,
            R.string.SpeechToTextInformerPrivateTitle,
            R.string.SpeechToTextInformerPrivateText,
            R.string.SpeechToTextLangDownloaded,
            R.string.SpeechToTextLangDownloading,
            R.string.SpeechToTextLiveText,
            R.string.SpeechToTextLiveTextInfo,
            R.string.SpeechToTextOnDevice2,
            R.string.SpeechToTextDictationHeader,
            R.string.SpeechToTextPageTitle,
            R.string.SpeechToTextOnDeviceInfo,
            R.string.SpeechToTextLearnMore,
            R.string.SpeechToTextLanguages,
            R.string.SpeechToTextDeleteModels,
            R.string.SpeechToTextDeleteTranscriptions,
            R.string.SpeechToTextTranscriptionsDeleted_one,
            R.string.SpeechToTextTranscriptionsDeleted_other,
            R.string.SpeechToTextDownload,
            R.string.SpeechToTextUpdate,
            R.string.SpeechToTextAccNotDownloaded,
            R.string.SpeechToTextAccDownloading,
            R.string.SpeechToTextAccDownloaded,
            R.string.SpeechToTextAccUpdateAvailable,
            R.string.SpeechToTextAccVariants,
            R.string.AccDescrHoldToDictate,
            R.string.SpeechToTextPrivacyTitle,
            R.string.SpeechToTextPrivacySubtitle,
            R.string.SpeechToTextPrivacyOnPhone,
            R.string.SpeechToTextPrivacyOnPhoneText,
            R.string.SpeechToTextPrivacyNothingLeaves,
            R.string.SpeechToTextPrivacyNothingLeavesText,
            R.string.SpeechToTextPrivacyCompact,
            R.string.SpeechToTextPrivacyCompactText,
            R.string.SpeechToTextPrivacyFully,
            R.string.SpeechToTextPrivacyFullyText,
            R.string.SpeechToTextPrivacyModels,
            R.string.SpeechToTextPrivacyModelsText,
            R.string.SpeechToTextPrivacyLanguages,
            R.string.SpeechToTextPrivacyLanguagesText,
            R.string.SpeechToTextPlateTitle,
            R.string.SpeechToTextCaptionsPlateTitle,
            R.string.SpeechToTextLearnMorePlain,
            R.string.SpeechToTextLearnMoreLink,
            R.string.SpeechToTextPrivacyDemo,
            R.string.SpeechToTextListening,
            R.string.SpeechToTextDownloadingModel,
            R.string.SpeechToTextDownloadingModels,
            R.string.SpeechToTextDownloadProgress,
            R.string.SpeechToTextDetecting,
            R.string.SpeechToTextNoText,
            R.string.SpeechToTextEnhance,
            R.string.SpeechToTextEnhancing,
            R.string.SpeechToTextApplyingStyle,
            R.string.SpeechToTextAllStyles,
            R.string.SpeechToTextSendAsText,
            R.string.SpeechToTextLiveCaptions,
            R.string.SpeechToTextLiveCaptionsOn,
            R.string.SpeechToTextLiveCaptionsOff,
            R.string.VideoPlayerLiveCaptions,
            R.string.VideoPlayerLiveCaptionsOn,
            R.string.VideoPlayerLiveCaptionsOff
        )
    }

    private fun isStockSupplement(key: String?): Boolean {
        if (key == null) return false
        return key.startsWith("SpeechToText") ||
            key.startsWith("VideoPlayerLiveCaptions") ||
            key == "AccDescrHoldToDictate"
    }

    private fun getSupplementString(name: String, res: Int): String? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        val id = if (res != 0) res else ctx.resources.getIdentifier(name, "string", ctx.packageName)
        if (id == 0) return null
        return resolve(requireTranslation = true) { it.getString(id) }
    }

    @JvmStatic
    fun getLocalString(key: String?, res: Int): String? {
        val name = key ?: getResourceName(res)
        if (res in stockSupplementIds || isStockSupplement(name)) return getSupplementString(name.orEmpty(), res)
        if (!isLocalOnlyString(name)) return null
        disguiseName(name)?.let { return it }
        val ctx = ApplicationLoader.applicationContext ?: return null
        val id = if (res != 0) res else ctx.resources.getIdentifier(name, "string", ctx.packageName)
        if (id == 0) return null
        return resolve { it.getString(id) } ?: getResourceString(id, null)
    }

    @JvmStatic
    fun formatPluralString(@PluralsRes res: Int, count: Int, vararg args: Any?): String {
        val format = resolve { it.getQuantityString(res, count) }
            ?: ApplicationLoader.applicationContext.resources.getQuantityString(res, count)
        return String.format(LocaleController.getInstance().currentLocale ?: Locale.getDefault(), format, count, *args)
    }

    @JvmStatic
    fun getLocalString(key: String?): String? = getLocalString(key, 0)

    // stock asset packs only hold strings.xml, fork strings stay plain android resources
    @JvmStatic
    fun getResourceString(res: Int, fallback: String?): String? {
        getLocalString(fallback)?.let { return it }
        if (res == 0) return null
        return try {
            ApplicationLoader.applicationContext.getString(res)
        } catch (_: Exception) {
            null
        }
    }

    private fun getResourceName(res: Int): String? {
        if (res == 0) return null
        val ctx = ApplicationLoader.applicationContext ?: return null
        return resNames.getOrPut(res) {
            try {
                ctx.resources.getResourceEntryName(res)
            } catch (_: Resources.NotFoundException) {
                ""
            }
        }.ifEmpty { null }
    }

    // when disguised, the app name must read as stock Telegram regardless of locale.
    private fun disguiseName(key: String?): String? {
        if (!ParanoiaHelper.isDisguised()) return null
        return when (key) {
            "AppName" -> "Telegram"
            "AppNameBeta" -> "Telegram Beta"
            "AppUpdate" -> "Update Telegram"
            "AppUpdateBeta" -> "Update Telegram Beta"
            else -> null
        }
    }

    private fun resolve(requireTranslation: Boolean = false, get: (Resources) -> String): String? {
        if (!ensureCache()) return null
        val def = try {
            get(cachedDefault!!)
        } catch (_: Exception) {
            return null
        }
        for (r in cachedCandidates) {
            val v = try {
                get(r)
            } catch (_: Exception) {
                continue
            }
            if (v != def) return v
        }
        return if (requireTranslation) null else def
    }

    @Synchronized
    private fun ensureCache(): Boolean {
        val info = try {
            LocaleController.getInstance().currentLocaleInfo
        } catch (_: Throwable) {
            null
        } ?: return false
        val key = "${info.shortName}|${info.baseLangCode}|${info.pluralLangCode}|${info.isLocal}"
        if (key == cachedKey) return cachedCandidates.isNotEmpty()
        cachedKey = key
        cachedDefault = null
        cachedCandidates = emptyList()
        val locales = candidatesFor(info)
        if (locales.isEmpty()) return false
        cachedDefault = buildResources(Locale.ROOT) ?: return false
        cachedCandidates = locales.mapNotNull { buildResources(it) }
        return cachedCandidates.isNotEmpty()
    }

    private fun buildResources(locale: Locale): Resources? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        val cfg = Configuration(ctx.resources.configuration)
        cfg.setLocale(locale)
        return try {
            ctx.createConfigurationContext(cfg).resources
        } catch (_: Throwable) {
            null
        }
    }

    fun candidatesFor(info: LocaleController.LocaleInfo): List<Locale> {
        val out = LinkedHashSet<Locale>()
        addFromRaw(out, info.pluralLangCode)
        addFromRaw(out, info.baseLangCode)
        addFromRaw(out, info.shortName)
        return out.toList()
    }

    private fun addFromRaw(out: MutableSet<Locale>, raw: String?) {
        if (raw.isNullOrEmpty()) return
        val norm = raw.lowercase().replace('_', '-')
        when {
            norm.startsWith("zh-hans") || norm.startsWith("zh-cn") -> {
                out.add(Locale.SIMPLIFIED_CHINESE); return
            }

            norm.startsWith("zh-hant") || norm.startsWith("zh-tw") -> {
                out.add(Locale.TRADITIONAL_CHINESE); return
            }
        }
        if (norm.startsWith("classic-")) {
            addFromRaw(out, norm.substring("classic-".length))
            return
        }
        val parts = norm.split("-").filter { p -> p.isNotEmpty() && p != "raw" && p != "beta" && p.all { it.isLetterOrDigit() } }
        if (parts.isEmpty()) return
        if (parts.size >= 2 && parts[1].length in 2..3) {
            out.add(Locale(parts[0], parts[1].uppercase()))
        }
        if (parts[0].length in 2..3) {
            out.add(Locale(parts[0]))
        }
    }
}
