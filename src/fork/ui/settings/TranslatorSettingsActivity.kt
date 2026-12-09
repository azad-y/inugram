package desu.inugram.ui.settings

import android.net.Uri
import android.text.InputType
// #if PLUGINS
import android.text.TextUtils
// #endif
import android.view.View
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.core.translate.TranslationFormats
import desu.inugram.helpers.InuUtils
// #if PLUGINS
import desu.inugram.helpers.plugins.telegram.PluginTranslation
// #endif
import desu.inugram.helpers.translate.BuiltInTranslationHelper
import desu.inugram.helpers.translate.TranslationProviderHelper
import desu.inugram.ui.showInputDialog
import desu.inugram.ui.settings.TranslationTargetActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.Premium.PremiumFeatureBottomSheet
import org.telegram.ui.PremiumPreviewFragment
import org.telegram.ui.RestrictedLanguagesSelectActivity

class TranslatorSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuTranslator)

    private val translateController get() = MessagesController.getInstance(currentAccount).translateController

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        fillServiceItems(items)
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_TRANSLATE_BUTTON,
                LocaleController.getString(R.string.ShowTranslateButton),
            ).setChecked(translateController.isContextTranslateEnabled)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON,
                LocaleController.getString(R.string.ShowTranslateChatButton),
            ).setChecked(translateController.isChatTranslateEnabled)
                .setLocked(!TranslationProviderHelper.canTranslateChats(currentAccount))
                .onBind(Utilities.Callback { view ->
                    (view as TextCheckCell).setCheckBoxIcon(
                        if (TranslationProviderHelper.canTranslateChats(currentAccount)) 0 else R.drawable.permission_locked
                    )
                })
        )
        items.add(
            UItem.asButton(
                BUTTON_TARGET_LANG,
                LocaleController.getString(R.string.InuTranslationTarget),
                targetLangLabel(),
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_DO_NOT_TRANSLATE,
                LocaleController.getString(R.string.DoNotTranslate),
                doNotTranslateLabel(),
            )
        )
        items.add(UItem.asShadow(null))
        items.add(
            UItem.asCheck(
                TOGGLE_IN_PLACE_TRANSLATION,
                LocaleController.getString(R.string.InuInPlaceTranslation),
            ).setChecked(InuConfig.IN_PLACE_TRANSLATION.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_TRANSLATE_WEB_PREVIEWS,
                LocaleController.getString(R.string.InuTranslateWebPreviews),
            ).setChecked(InuConfig.TRANSLATE_WEB_PREVIEWS.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_INSTANT_VIEW_OFFLINE,
                LocaleController.getString(R.string.InuInstantViewOfflineTranslate),
            ).setChecked(InuConfig.INSTANT_VIEW_OFFLINE_TRANSLATE.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_AUTO_TRANSLATE_CHANNELS,
                LocaleController.getString(R.string.InuAutoTranslateChannels),
            ).setChecked(InuConfig.AUTO_TRANSLATE_CHANNELS.value)
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuAutoTranslateChannelsInfo)))
        items.add(
            UItem.asCheck(
                TOGGLE_KEEP_ORIGINAL,
                LocaleController.getString(R.string.InuKeepOriginalAfterTranslation),
            ).setChecked(InuConfig.KEEP_ORIGINAL_AFTER_TRANSLATION.value)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_AUTO_DETECT_LANG,
                LocaleController.getString(R.string.InuTranslateAutoDetectLang),
            ).setChecked(InuConfig.TRANSLATE_AUTO_DETECT_LANG.value)
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuTranslateAutoDetectLangInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_IN_PLACE_TRANSLATION -> {
                val new = InuConfig.IN_PLACE_TRANSLATION.toggle()
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_TRANSLATE_WEB_PREVIEWS -> {
                val new = InuConfig.TRANSLATE_WEB_PREVIEWS.toggle()
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_INSTANT_VIEW_OFFLINE -> {
                val new = InuConfig.INSTANT_VIEW_OFFLINE_TRANSLATE.toggle()
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_AUTO_TRANSLATE_CHANNELS -> {
                val new = InuConfig.AUTO_TRANSLATE_CHANNELS.toggle()
                if (new) {
                    val globalSettings = MessagesController.getGlobalMainSettings()
                    if (!globalSettings.contains("translate_to_language")) {
                        globalSettings.edit { putString("translate_to_language", "fa") }
                    }
                }
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_KEEP_ORIGINAL -> {
                val new = InuConfig.KEEP_ORIGINAL_AFTER_TRANSLATION.toggle()
                (view as? TextCheckCell)?.isChecked = new
                NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.updateInterfaces, 0)
            }

            TOGGLE_AUTO_DETECT_LANG -> {
                val new = InuConfig.TRANSLATE_AUTO_DETECT_LANG.toggle()
                (view as? TextCheckCell)?.isChecked = new
            }

            TOGGLE_SHOW_TRANSLATE_BUTTON -> {
                val new = !translateController.isContextTranslateEnabled
                translateController.isContextTranslateEnabled = new
                (view as? TextCheckCell)?.isChecked = new
                NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.updateSearchSettings)
            }

            TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON -> {
                val new = !translateController.isChatTranslateEnabled
                if (new && !TranslationProviderHelper.canTranslateChats(currentAccount)) {
                    showDialog(
                        PremiumFeatureBottomSheet(
                            this,
                            PremiumPreviewFragment.PREMIUM_FEATURE_TRANSLATIONS,
                            false,
                        )
                    )
                    return
                }
                translateController.isChatTranslateEnabled = new
                (view as? TextCheckCell)?.isChecked = new
                NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.updateSearchSettings)
            }

            BUTTON_DO_NOT_TRANSLATE -> presentFragment(RestrictedLanguagesSelectActivity())

            BUTTON_PROVIDER -> showProviderDialog()

            TOGGLE_MICROSOFT_FALLBACK -> {
                val new = InuConfig.TRANSLATION_MICROSOFT_FALLBACK.toggle()
                (view as? TextCheckCell)?.isChecked = new
            }

            BUTTON_AI_URL -> editAiAddress()
            BUTTON_AI_KEY -> editAiKey()
            BUTTON_AI_MODEL -> editAiModel()
            BUTTON_TEST -> testService()

            BUTTON_TARGET_LANG -> presentFragment(TranslationTargetActivity())
        }
    }

    private fun usesPlugin(): Boolean =
        // #if PLUGINS
        InuConfig.TRANSLATION_PROVIDER.value.isNotEmpty()
        // #else
        false
        // #endif

    private fun fillServiceItems(items: ArrayList<UItem>) {
        items.add(
            UItem.asButton(
                BUTTON_PROVIDER,
                LocaleController.getString(R.string.InuTranslationProvider),
                providerLabel(),
            )
        )
        var info: CharSequence? = null
        if (!usesPlugin()) {
            val ai = BuiltInTranslationHelper.aiService()
            if (ai != null) {
                if (ai.address == null) {
                    items.add(
                        UItem.asButton(
                            BUTTON_AI_URL,
                            LocaleController.getString(R.string.InuTranslationAiUrl),
                            valueOrNotSet(Uri.parse(InuConfig.TRANSLATION_AI_URL.value).host.orEmpty()),
                        )
                    )
                }
                items.add(
                    UItem.asButton(
                        BUTTON_AI_KEY,
                        LocaleController.getString(R.string.InuTranslationAiKey),
                        valueOrNotSet(if (ai.key.value.isEmpty()) "" else "••••••"),
                    )
                )
                items.add(
                    UItem.asButton(
                        BUTTON_AI_MODEL,
                        LocaleController.getString(R.string.InuTranslationAiModel),
                        valueOrNotSet(ai.model.value),
                    )
                )
                info = LocaleController.getString(R.string.InuTranslationAiInfo)
            } else if (InuConfig.TRANSLATION_ENGINE.value == BuiltInTranslationHelper.MICROSOFT) {
                info = LocaleController.getString(R.string.InuTranslationMicrosoftInfo)
            } else {
                items.add(
                    UItem.asCheck(
                        TOGGLE_MICROSOFT_FALLBACK,
                        LocaleController.getString(R.string.InuTranslationMicrosoftFallback),
                    ).setChecked(InuConfig.TRANSLATION_MICROSOFT_FALLBACK.value)
                )
                info = LocaleController.getString(R.string.InuTranslationMicrosoftFallbackInfo)
            }
            items.add(UItem.asButton(BUTTON_TEST, LocaleController.getString(R.string.InuTranslationTest)))
        }
        // #if PLUGINS
        val pluginsInfo = AndroidUtilities.replaceArrows(
            AndroidUtilities.replaceSingleTag(LocaleController.getString(R.string.InuTranslationProviderInfo)) {
                presentFragment(PluginsActivity())
            },
            true,
        )
        info = info?.let { TextUtils.concat(it, "\n\n", pluginsInfo) } ?: pluginsInfo
        // #endif
        items.add(UItem.asShadow(info))
    }

    private fun showProviderDialog() {
        val services = BuiltInTranslationHelper.SERVICES
        val builtIn = services.map { RadioDialogBuilder.Item(LocaleController.getString(BuiltInTranslationHelper.name(it))) }
        var items = builtIn
        var selectedIndex = services.indexOf(InuConfig.TRANSLATION_ENGINE.value).coerceAtLeast(0)
        // #if PLUGINS
        val providers = PluginTranslation.providers
        items = builtIn + providers.map { RadioDialogBuilder.Item(it.name, LocaleController.formatString(R.string.InuTranslationProviderFromPlugin, it.session.manifest.name)) }
        val selected = InuConfig.TRANSLATION_PROVIDER.value
        if (selected.isNotEmpty()) {
            selectedIndex = providers.indexOfFirst { it.key == selected }.let { if (it < 0) -1 else it + builtIn.size }
        }
        // #endif
        val dialog = RadioDialogBuilder(context, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTranslationProvider))
            .setItems(items, selectedIndex) { _, index ->
                if (index < builtIn.size) {
                    InuConfig.TRANSLATION_ENGINE.value = services[index]
                    InuConfig.TRANSLATION_PROVIDER.value = ""
                }
                // #if PLUGINS
                else InuConfig.TRANSLATION_PROVIDER.value = providers[index - builtIn.size].key
                // #endif
                listView?.adapter?.update(true)
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateSearchSettings)
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.newsSettingsUpdated)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create()
        showDialog(dialog)
    }

    private fun providerLabel(): String {
        // #if PLUGINS
        val selected = InuConfig.TRANSLATION_PROVIDER.value
        if (selected.isNotEmpty()) {
            return PluginTranslation.findProvider(selected)?.name
                ?: LocaleController.getString(R.string.InuTranslationProviderUnavailable)
        }
        // #endif
        return LocaleController.getString(BuiltInTranslationHelper.selectedName())
    }

    private fun valueOrNotSet(value: String): String =
        value.ifEmpty { LocaleController.getString(R.string.InuTranslationAiNotSet) }

    private fun editAiAddress() {
        showInputDialog(
            fragment = this,
            title = LocaleController.getString(R.string.InuTranslationAiUrl),
            hint = "https://api.example.com/v1",
            initialText = InuConfig.TRANSLATION_AI_URL.value,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        ) { text ->
            if (text.isNotEmpty() && TranslationFormats.chatCompletionsUrl(text) == null) return@showInputDialog false
            // a key belongs to the service it was typed for, never carry it to another one
            if (Uri.parse(text).host != Uri.parse(InuConfig.TRANSLATION_AI_URL.value).host &&
                InuConfig.TRANSLATION_AI_URL.value.isNotEmpty()
            ) {
                InuConfig.TRANSLATION_AI_KEY.value = ""
            }
            InuConfig.TRANSLATION_AI_URL.value = text
            listView?.adapter?.update(true)
            true
        }
    }

    private fun editAiKey() {
        val service = BuiltInTranslationHelper.aiService() ?: return
        showInputDialog(
            fragment = this,
            title = LocaleController.getString(R.string.InuTranslationAiKey),
            hint = LocaleController.getString(R.string.InuTranslationAiKeyHint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        ) { text ->
            service.key.value = text
            listView?.adapter?.update(true)
            true
        }
    }

    private fun editAiModel() {
        val service = BuiltInTranslationHelper.aiService() ?: return
        showInputDialog(
            fragment = this,
            title = LocaleController.getString(R.string.InuTranslationAiModel),
            hint = LocaleController.getString(R.string.InuTranslationAiModelHint),
            initialText = service.model.value,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        ) { text ->
            service.model.value = text
            listView?.adapter?.update(true)
            true
        }
    }

    private fun testService() {
        val target = TranslateAlert2.getToLanguage().takeUnless { it.startsWith("en") } ?: "fa"
        BuiltInTranslationHelper.test("Hello! How are you today?", target) { result, millis ->
            if (parentActivity == null) return@test
            val message = result.fold(
                { "$it\n\n$millis ms" },
                { "${it.message}\n\n$millis ms" },
            )
            showDialog(
                AlertDialog.Builder(context, resourceProvider)
                    .setTitle(
                        LocaleController.getString(
                            if (result.isSuccess) R.string.InuTranslationTestPassed else R.string.InuTranslationTestFailed
                        )
                    )
                    .setMessage(message)
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .create()
            )
        }
    }

    private fun targetLangLabel(): String {
        if (!MessagesController.getGlobalMainSettings().contains("translate_to_language")) {
            return LocaleController.getString(R.string.InuTranslationTargetFollowApp)
        }
        val code = TranslateAlert2.getToLanguage()
        return TranslateAlert2.languageName(code)?.let { TranslateAlert2.capitalFirst(it) } ?: code.uppercase()
    }

    private fun doNotTranslateLabel(): String {
        val langs = RestrictedLanguagesSelectActivity.getRestrictedLanguages()
        if (langs.isEmpty()) return LocaleController.getString(R.string.None)
        if (langs.size > 2) return LocaleController.formatPluralString("Languages", langs.size)
        return langs.joinToString(", ") {
            TranslateAlert2.languageName(it)?.let { name -> TranslateAlert2.capitalFirst(name) } ?: it.uppercase()
        }
    }

    companion object {
        private val TOGGLE_IN_PLACE_TRANSLATION = InuUtils.generateId()
        private val TOGGLE_TRANSLATE_WEB_PREVIEWS = InuUtils.generateId()
        private val TOGGLE_AUTO_TRANSLATE_CHANNELS = InuUtils.generateId()
        private val TOGGLE_INSTANT_VIEW_OFFLINE = InuUtils.generateId()
        private val TOGGLE_KEEP_ORIGINAL = InuUtils.generateId()
        private val TOGGLE_AUTO_DETECT_LANG = InuUtils.generateId()
        private val TOGGLE_SHOW_TRANSLATE_BUTTON = InuUtils.generateId()
        private val TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON = InuUtils.generateId()
        private val BUTTON_DO_NOT_TRANSLATE = InuUtils.generateId()
        private val BUTTON_TARGET_LANG = InuUtils.generateId()
        private val BUTTON_PROVIDER = InuUtils.generateId()
        private val TOGGLE_MICROSOFT_FALLBACK = InuUtils.generateId()
        private val BUTTON_AI_URL = InuUtils.generateId()
        private val BUTTON_AI_KEY = InuUtils.generateId()
        private val BUTTON_AI_MODEL = InuUtils.generateId()
        private val BUTTON_TEST = InuUtils.generateId()

        @JvmField val PAGE = SearchRegistry.Page(
            slug = "translator",
            titleRes = R.string.InuTranslator,
            iconRes = R.drawable.msg_translate,
            factory = ::TranslatorSettingsActivity,
            entries = listOf(
                SearchRegistry.Entry("translation-provider", R.string.InuTranslationProvider, BUTTON_PROVIDER),
                SearchRegistry.Entry("translation-microsoft-fallback", R.string.InuTranslationMicrosoftFallback, TOGGLE_MICROSOFT_FALLBACK),
                SearchRegistry.Entry("translation-ai-url", R.string.InuTranslationAiUrl, BUTTON_AI_URL),
                SearchRegistry.Entry("translation-ai-key", R.string.InuTranslationAiKey, BUTTON_AI_KEY),
                SearchRegistry.Entry("translation-ai-model", R.string.InuTranslationAiModel, BUTTON_AI_MODEL),
                SearchRegistry.Entry("translation-test", R.string.InuTranslationTest, BUTTON_TEST),
                SearchRegistry.Entry("show-translate-button", R.string.ShowTranslateButton, TOGGLE_SHOW_TRANSLATE_BUTTON),
                SearchRegistry.Entry("show-translate-chat-button", R.string.ShowTranslateChatButton, TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON),
                SearchRegistry.Entry("translation-target", R.string.InuTranslationTarget, BUTTON_TARGET_LANG),
                SearchRegistry.Entry("do-not-translate", R.string.DoNotTranslate, BUTTON_DO_NOT_TRANSLATE),
                SearchRegistry.Entry("in-place-translation", R.string.InuInPlaceTranslation, TOGGLE_IN_PLACE_TRANSLATION),
                SearchRegistry.Entry("translate-web-previews", R.string.InuTranslateWebPreviews, TOGGLE_TRANSLATE_WEB_PREVIEWS),
                SearchRegistry.Entry("instant-view-offline-translate", R.string.InuInstantViewOfflineTranslate, TOGGLE_INSTANT_VIEW_OFFLINE),
                SearchRegistry.Entry("auto-translate-channels", R.string.InuAutoTranslateChannels, TOGGLE_AUTO_TRANSLATE_CHANNELS),
                SearchRegistry.Entry("keep-original-after-translation", R.string.InuKeepOriginalAfterTranslation, TOGGLE_KEEP_ORIGINAL),
                SearchRegistry.Entry("translate-auto-detect-lang", R.string.InuTranslateAutoDetectLang, TOGGLE_AUTO_DETECT_LANG),
            ),
        )
    }
}
