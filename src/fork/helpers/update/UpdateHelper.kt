package desu.inugram.helpers.update

import android.content.DialogInterface
import android.os.Build
import android.os.Looper
import android.util.Base64
import androidx.core.view.doOnLayout
import desu.inugram.InuConfig
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.ui.ChangelogSheet
import desu.inugram.ui.settings.WhatsNewActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BetaUpdate
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.BuildVars
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.RichMessageLayout
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity
import java.lang.ref.WeakReference

object UpdateHelper {
    const val USERNAME = "InugramCI"
    private const val CHECK_INTERVAL_MS = 4L * 60 * 60 * 1000
    private const val CHECK_LIMIT = 10

    val packageInfo by lazy {
        ApplicationLoader.applicationContext.packageManager.getPackageInfo(
            ApplicationLoader.applicationContext.packageName,
            0
        )
    }

    @JvmStatic
    val stockVersionName by lazy {
        packageInfo.versionName?.replace(Regex("-[0-9a-f]{7}$"), "") ?: ""
    }

    fun getVersionInfoString(): String {
        return LocaleController.formatString(
            R.string.InuVersion,
            packageInfo.versionCode,
            stockVersionName,
            BuildConfig.STOCK_VERSION_CODE,
            LocaleController.getString(
                if (BuildConfig.INU_PLUGINLESS) R.string.InuBuildPluginless else R.string.InuBuildFull
            )
        )
    }

    @JvmStatic
    fun getFullVersionInfo(): String {
        if (ParanoiaHelper.isDisguised()) {
            return "Telegram for Android v${stockVersionName} (${BuildConfig.STOCK_VERSION_CODE})\ndirect ${Build.CPU_ABI} ${Build.CPU_ABI2}"
        }
        return "${getVersionInfoString()}\nBuilt on: ${BuildVars.BUILD_DATE}"
    }

    @Volatile
    private var inflight = false

    @Volatile
    var pendingBetaUpdate: BetaUpdate? = null
        private set

    // applyUpdate doesn't post appUpdateAvailable itself — the caller does it, via
    // revealPendingUpdate, once the changelog dialog is on screen (so the bar slides in behind
    // the dialog instead of visibly popping into the page underneath).
    @JvmStatic
    fun revealPendingUpdate() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable, true)
    }

    fun checkForCustomUpdate(force: Boolean, whenDone: Runnable?) {
        if (!InuConfig.UPDATES_ENABLED.value) {
            whenDone?.run()
            return
        }
        if (!force && System.currentTimeMillis() - InuConfig.UPDATE_LAST_CHECK_MS.value < CHECK_INTERVAL_MS) {
            whenDone?.run()
            return
        }
        check { whenDone?.run() }
    }

    // a pending update saved by an older build carries plain text there
    fun getChangelog(update: TLRPC.TL_help_appUpdate): TL_iv.RichMessage? {
        val bytes = runCatching { Base64.decode(update.text, Base64.NO_WRAP) }.getOrNull() ?: return null
        val data = SerializedData(bytes)
        val changelog = TL_iv.RichMessage.TLdeserialize(data, data.readInt32(false), false)
        data.cleanup()
        return changelog
    }

    fun clearPending() {
        pendingBetaUpdate = null
        SharedConfig.pendingAppUpdate = null
        SharedConfig.saveConfig()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable, false)
    }

    @JvmStatic
    fun clearPendingIfInstalled() {
        val pending = SharedConfig.pendingAppUpdate ?: return
        // updates found by older builds point at a telegram file instead of a download url
        if (pending.url.isNullOrEmpty() || pending.version == currentBuild().versionCode.toString()) {
            clearPending()
        }
    }

    fun startDownload() {
        val update = SharedConfig.pendingAppUpdate ?: return
        val document = update.document ?: return
        val url = update.url ?: return
        UpdateDownloader.start(document, url)
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading)
    }

    fun cancelDownload() {
        SharedConfig.pendingAppUpdate?.document?.let(UpdateDownloader::cancel)
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading)
    }

    fun isDownloading(document: TLRPC.Document): Boolean = UpdateDownloader.isDownloading(document)

    fun downloadProgress(document: TLRPC.Document): Float = UpdateDownloader.progress(document)

    fun check(callback: ((CheckResult) -> Unit)?) {
        if (BuildConfig.INU_BUILD_TYPE == "debug") {
            callback?.invoke(CheckResult.UpToDate)
            return
        }
        if (inflight) {
            callback?.invoke(CheckResult.InFlight)
            return
        }
        inflight = true
        val variant = currentVariant()
        fetchReleases(CHECK_LIMIT) { entries, error ->
            inflight = false
            InuConfig.UPDATE_LAST_CHECK_MS.value = System.currentTimeMillis()
            if (entries == null) {
                callback?.invoke(CheckResult.Error(error.orEmpty()))
                return@fetchReleases
            }
            val current = currentBuild()
            val newer = entries
                .filter { (it.apk(variant)?.verCode ?: 0) > current.versionCode }
                .sortedByDescending { it.apk(variant)!!.verCode }
            val latest = newer.firstOrNull()?.apk(variant)
            if (latest == null) {
                clearPending()
                callback?.invoke(CheckResult.UpToDate)
                return@fetchReleases
            }
            writeStashedReleases(newer.mapNotNull { createRelease(it, variant) })
            callback?.invoke(CheckResult.Updated(applyUpdate(newer.first(), latest, current)))
        }
    }

    fun prepareVariantSwitch(callback: (VariantSwitchResult) -> Unit) {
        if (BuildConfig.INU_BUILD_TYPE == "debug") {
            callback(VariantSwitchResult.Unavailable)
            return
        }
        if (inflight) {
            callback(VariantSwitchResult.InFlight)
            return
        }
        inflight = true
        val other = if (BuildConfig.INU_PLUGINLESS) "full" else "pluginless"
        fetchReleases(CHECK_LIMIT) { entries, error ->
            inflight = false
            if (entries == null) {
                callback(VariantSwitchResult.Error(error.orEmpty()))
                return@fetchReleases
            }
            val apk = entries.mapNotNull { it.apk(other) }.maxByOrNull { it.verCode }
            callback(
                if (apk == null || apk.verCode < currentBuild().versionCode) VariantSwitchResult.Unavailable
                else VariantSwitchResult.Ready(VariantSwitch(apk.toDocument(), apk.url))
            )
        }
    }

    fun startVariantSwitchDownload(variantSwitch: VariantSwitch) {
        UpdateDownloader.start(variantSwitch.document, variantSwitch.url)
    }

    fun cancelVariantSwitchDownload(variantSwitch: VariantSwitch) {
        UpdateDownloader.cancel(variantSwitch.document)
    }

    private fun fetchReleases(limit: Int, callback: (entries: List<GithubReleases.Entry>?, error: String?) -> Unit) {
        Thread {
            val result = runCatching { GithubReleases.fetch(limit) }
            AndroidUtilities.runOnUIThread {
                callback(result.getOrNull(), result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName })
            }
        }.start()
    }

    // ponytail: no pagination, the newest `limit` releases are all anyone gets to see
    fun loadReleases(
        limit: Int,
        versions: IntRange = 1..currentBuild().versionCode,
        callback: (List<Release>?) -> Unit,
    ) {
        val variant = currentVariant()
        fetchReleases(limit) { entries, _ ->
            callback(entries?.mapNotNull { createRelease(it, variant) }?.filter { it.verCode in versions })
        }
    }

    private fun createRelease(entry: GithubReleases.Entry, variant: String): Release? {
        val apk = entry.apk(variant) ?: return null
        val changelog = GithubReleases.changelog(entry.body)
        changelog.blocks.add(0, TL_iv.pageBlockHeading1().apply {
            text = TL_iv.textPlain().apply { text = "v${apk.verCode}" }
        })
        return Release(apk.verCode, changelog)
    }

    private fun isUpdatedInstall() = packageInfo.firstInstallTime != packageInfo.lastUpdateTime

    fun hasUnseenWhatsNew(): Boolean {
        val seen = InuConfig.WHATS_NEW_SEEN_BUILD.value
        return if (seen == 0) isUpdatedInstall() else seen < currentBuild().versionCode
    }

    // the update dialog marks the build it is about to download, ahead of the installed one
    fun markWhatsNewSeen(build: Int = currentBuild().versionCode) {
        InuConfig.WHATS_NEW_SEEN_BUILD.value = maxOf(InuConfig.WHATS_NEW_SEEN_BUILD.value, build)
    }

    // in-process only: whether the stash was already found to hold nothing for this build
    @Volatile
    private var whatsNewChecked = false

    private var whatsNewSheetActivity: WeakReference<LaunchActivity>? = null

    private val passcodeObserver = object : NotificationCenter.NotificationCenterDelegate {
        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.passcodeDismissed)
            AndroidUtilities.runOnUIThread { maybeShowWhatsNew(LaunchActivity.instance ?: return@runOnUIThread) }
        }
    }

    private fun writeStashedReleases(releases: List<Release>) {
        val data = SerializedData()
        data.writeInt32(releases.size)
        for (release in releases) {
            data.writeInt32(release.verCode)
            release.changelog.serializeToStream(data)
        }
        InuConfig.WHATS_NEW_STASH.value = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP)
        data.cleanup()
        whatsNewChecked = false
    }

    private fun readStashedReleases(): List<Release> {
        val stash = InuConfig.WHATS_NEW_STASH.value
        if (stash.isEmpty()) return emptyList()
        var data: SerializedData? = null
        return try {
            data = SerializedData(Base64.decode(stash, Base64.NO_WRAP))
            List(data.readInt32(true)) {
                val verCode = data.readInt32(true)
                Release(verCode, TL_iv.RichMessage.TLdeserialize(data, data.readInt32(true), true))
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            data?.cleanup()
        }
    }

    // the stash survives until the user closes the sheet: an activity recreated during startup
    // takes a sheet shown on it down without dismissing it, so the next resume shows it again
    fun maybeShowWhatsNew(activity: LaunchActivity) {
        if (whatsNewChecked || whatsNewSheetActivity?.get() === activity) return
        val current = currentBuild().versionCode
        val seen = InuConfig.WHATS_NEW_SEEN_BUILD.value
        val releases = readStashedReleases().filter { it.verCode in seen + 1..current }
        if (releases.isEmpty()) {
            whatsNewChecked = true
            return
        }
        if (!InuConfig.WHATS_NEW_ON_UPDATE.value || ParanoiaHelper.isDisguised()) {
            InuConfig.WHATS_NEW_STASH.value = ""
            whatsNewChecked = true
            return
        }
        if (AndroidUtilities.needShowPasscode(false) || SharedConfig.isWaitingForPasscodeEnter) {
            NotificationCenter.getGlobalInstance().addObserver(passcodeObserver, NotificationCenter.passcodeDismissed)
            return
        }
        whatsNewSheetActivity = WeakReference(activity)
        // stock sheets size their header and insets from the global system bar sizes, which a cold
        // start only fills in during the activity's first layout. Waiting for the main thread to go
        // idle after that keeps the open animation out of the startup work
        activity.window.decorView.doOnLayout {
            Looper.myQueue().addIdleHandler {
                var disabled = false
                ChangelogSheet(
                    activity,
                    LocaleController.getString(R.string.InuWhatsNew),
                    releases.map {
                        RichMessageLayout.PreviewView(activity, UserConfig.selectedAccount, null).apply {
                            set(it.changelog)
                            setPadding(AndroidUtilities.dp(23f), AndroidUtilities.dp(15f), AndroidUtilities.dp(23f), AndroidUtilities.dp(8f))
                        }
                    },
                    LocaleController.getString(R.string.InuWhatsNewDontShowAgain),
                    {
                        InuConfig.WHATS_NEW_ON_UPDATE.value = false
                        disabled = true
                    },
                    LocaleController.getString(R.string.OK),
                    {},
                ).apply {
                    setOnDismissListener(DialogInterface.OnDismissListener {
                        InuConfig.WHATS_NEW_STASH.value = ""
                        markWhatsNewSeen()
                        whatsNewChecked = true
                        whatsNewSheetActivity = null
                        if (disabled) {
                            BulletinFactory.global().createSimpleBulletin(
                                R.raw.info,
                                LocaleController.getString(R.string.InuWhatsNewDisabled),
                                AndroidUtilities.replaceSingleTag(LocaleController.getString(R.string.InuWhatsNewDisabledInfo)) {
                                    LaunchActivity.getSafeLastFragment()?.presentFragment(WhatsNewActivity())
                                },
                            ).show()
                        }
                    })
                }.show()
                false
            }
        }
    }

    private fun applyUpdate(
        entry: GithubReleases.Entry,
        apk: GithubReleases.Apk,
        current: CurrentBuild,
    ): TLRPC.TL_help_appUpdate {
        val changelog = GithubReleases.changelog(entry.body)
        val data = SerializedData(changelog.objectSize)
        changelog.serializeToStream(data)

        val updateObj = TLRPC.TL_help_appUpdate().apply {
            // 2: document, 4: url
            flags = flags or 2 or 4
            id = apk.verCode
            version = apk.verCode.toString()
            // stash the serialized changelog in the otherwise plain text field
            text = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP)
            document = apk.toDocument()
            url = apk.url
        }
        data.cleanup()

        SharedConfig.pendingAppUpdate = updateObj
        SharedConfig.pendingAppUpdateBuildVersion = current.versionCode
        SharedConfig.saveConfig()
        pendingBetaUpdate = BetaUpdate(apk.appVerName, apk.verCode, null)
        return updateObj
    }

    @Suppress("DEPRECATION")
    private fun currentBuild(): CurrentBuild = CurrentBuild(packageInfo.versionCode)

    private fun currentVariant(): String = if (BuildConfig.INU_PLUGINLESS) "pluginless" else "full"

    sealed class CheckResult {
        object InFlight : CheckResult()
        object UpToDate : CheckResult()
        data class Updated(val update: TLRPC.TL_help_appUpdate) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    sealed class VariantSwitchResult {
        object InFlight : VariantSwitchResult()
        object Unavailable : VariantSwitchResult()
        data class Ready(val variantSwitch: VariantSwitch) : VariantSwitchResult()
        data class Error(val message: String) : VariantSwitchResult()
    }

    class VariantSwitch internal constructor(
        val document: TLRPC.Document,
        internal val url: String,
    )

    class Release(val verCode: Int, val changelog: TL_iv.RichMessage)

    private data class CurrentBuild(
        val versionCode: Int,
    )
}
