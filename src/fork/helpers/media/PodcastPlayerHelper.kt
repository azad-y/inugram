package desu.inugram.helpers.media

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.SeekBarView
import kotlin.math.roundToInt

/** Extra controls of the stock music player for long tracks: skip, sleep timer, per-podcast speed. */
object PodcastPlayerHelper {
    const val CONTROLS_HEIGHT = 56

    // height of the whole panel, the stock one is 179 plus 52 for the profile button
    private const val PANEL_HEIGHT = 260
    private const val STOCK_HEIGHT = 179

    // stock keeps the playback position and the speed button from this length on
    private const val MIN_DURATION_SEC = 10 * 60
    private const val SKIP_MS = 15_000L
    private const val MIN_SPEED = 0.5f
    private const val MAX_SPEED = 3f
    private val SPEEDS = floatArrayOf(0.8f, 1f, 1.2f, 1.5f, 1.8f, 2f)
    private val SLEEP_MINUTES = intArrayOf(5, 15, 30, 45, 60)

    private var sleepAt = 0L
    private val sleepRunnable = Runnable {
        sleepAt = 0L
        val controller = MediaController.getInstance()
        val message = controller.playingMessageObject
        if (message != null && !controller.isMessagePaused) {
            controller.pauseMessage(message)
        }
    }

    @JvmStatic
    fun isActive(message: MessageObject?): Boolean =
        InuConfig.PODCAST_PLAYER.value && message != null && message.isMusic &&
            message.duration.toInt() >= MIN_DURATION_SEC

    private val speeds by lazy {
        ApplicationLoader.applicationContext.getSharedPreferences("inu_podcast_speed", Context.MODE_PRIVATE)
    }

    // the performer tag is the podcast name; files without it are grouped by chat
    private fun speedKey(message: MessageObject): String {
        val author = message.getMusicAuthor(false)?.trim()
        return if (author.isNullOrEmpty()) "chat:${message.dialogId}" else "author:$author"
    }

    @JvmStatic
    fun speedFor(message: MessageObject, stockSpeed: Float): Float {
        if (!isActive(message)) return stockSpeed
        val speed = speeds.getFloat(speedKey(message), 1f)
        if (speed != stockSpeed) {
            AndroidUtilities.runOnUIThread {
                NotificationCenter.getGlobalInstance()
                    .postNotificationName(NotificationCenter.messagePlayingSpeedChanged)
            }
        }
        return speed
    }

    @JvmStatic
    fun saveSpeed(message: MessageObject?, speed: Float) {
        if (message == null || !isActive(message)) return
        speeds.edit().putFloat(speedKey(message), speed).apply()
    }

    private fun skip(deltaMs: Long) {
        val controller = MediaController.getInstance()
        val message = controller.playingMessageObject ?: return
        val duration = controller.duration
        val position = controller.getProgressMs(message)
        if (duration <= 0 || position < 0) return
        val target = (position + deltaMs).coerceIn(0L, maxOf(0L, duration - 1000))
        if (!controller.seekToProgressMs(message, target)) return
        // refresh the seek bar even while paused
        message.audioProgress = target / duration.toFloat()
        message.audioProgressSec = (target / 1000).toInt()
        NotificationCenter.getInstance(message.currentAccount).postNotificationName(
            NotificationCenter.messagePlayingProgressDidChanged, message.id, message.audioProgress,
        )
    }

    private fun setSleepTimer(minutes: Int) {
        AndroidUtilities.cancelRunOnUIThread(sleepRunnable)
        if (minutes <= 0) {
            sleepAt = 0L
            return
        }
        sleepAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        AndroidUtilities.runOnUIThread(sleepRunnable, minutes * 60_000L)
    }

    private fun sleepLabel(): String {
        val left = sleepAt - SystemClock.elapsedRealtime()
        if (sleepAt == 0L || left <= 0) return LocaleController.getString(R.string.InuSleepTimer)
        val seconds = (left / 1000).toInt()
        return "${LocaleController.getString(R.string.InuSleepTimer)} ${AndroidUtilities.formatShortDuration(seconds)}"
    }

    private fun showSleepDialog(context: Context, resourcesProvider: Theme.ResourcesProvider?, onChange: () -> Unit) {
        val items = SLEEP_MINUTES.map { LocaleController.formatString(R.string.InuSleepTimerMinutes, it) as CharSequence } +
            LocaleController.getString(R.string.InuSleepTimerOff)
        AlertDialog.Builder(context, resourcesProvider)
            .setTitle(LocaleController.getString(R.string.InuSleepTimer))
            .setItems(items.toTypedArray()) { _, which ->
                setSleepTimer(SLEEP_MINUTES.getOrElse(which) { 0 })
                onChange()
            }
            .show()
    }

    /** how much taller than stock the player is, [profileRow] being the height of the profile button */
    @JvmStatic
    fun extraHeight(profileRow: Int): Int = PANEL_HEIGHT - STOCK_HEIGHT - profileRow

    /** +15, playback speed, -15 */
    @JvmStatic
    fun createControls(context: Context, resourcesProvider: Theme.ResourcesProvider?): View {
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider)
        fun button(text: CharSequence, description: CharSequence, onClick: () -> Unit) = TextView(context).apply {
            this.text = text
            contentDescription = description
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            typeface = AndroidUtilities.bold()
            setTextColor(accent)
            background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), 2)
            setOnClickListener { onClick() }
        }

        val back = button("−15", LocaleController.getString(R.string.InuSkipBack)) { skip(-SKIP_MS) }
        val forward = button("+15", LocaleController.getString(R.string.InuSkipForward)) { skip(SKIP_MS) }

        lateinit var speed: TextView
        val update = { speed.text = speedLabel(MediaController.getInstance().getPlaybackSpeed(true)) }
        speed = button("", LocaleController.getString(R.string.AccDescrPlayerSpeed)) {
            showSpeedSheet(context, resourcesProvider, update)
        }.apply {
            // Material 3 tonal button
            background = Theme.createSimpleSelectorRoundRectDrawable(
                AndroidUtilities.dp(20f), Theme.multAlpha(accent, 0.18f), Theme.multAlpha(accent, 0.3f),
            )
        }
        update()

        val ticker = object : Runnable {
            override fun run() {
                update()
                AndroidUtilities.runOnUIThread(this, 500)
            }
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // same order in every language: it follows the right-to-left progress bar
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            visibility = View.GONE
            addView(forward, LayoutHelper.createLinear(0, 48, 1f))
            addView(speed, LayoutHelper.createLinear(96, 40))
            addView(back, LayoutHelper.createLinear(0, 48, 1f))
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = ticker.run()
                override fun onViewDetachedFromWindow(v: View) = AndroidUtilities.cancelRunOnUIThread(ticker)
            })
        }
    }

    /** shows the player's three-dot menu as a Material 3 surface: large corners, primary-tinted */
    @JvmStatic
    fun showMenu(menu: ItemOptions, resourcesProvider: Theme.ResourcesProvider?) {
        val radius = AndroidUtilities.dp(24f)
        menu.setMenuGlassRadius(radius)
        menu.show()
        val layout = menu.layout ?: return
        val surface = Theme.blendOver(
            Theme.getColor(Theme.key_actionBarDefaultSubmenuBackground, resourcesProvider),
            Theme.multAlpha(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider), 0.1f),
        )
        val popups = if (layout is ActionBarPopupWindow.ActionBarPopupWindowLayout) listOf(layout)
        else (0 until layout.childCount).map { layout.getChildAt(it) }
            .filterIsInstance<ActionBarPopupWindow.ActionBarPopupWindowLayout>()
        for (popup in popups) {
            val shape = GradientDrawable().apply {
                cornerRadius = radius.toFloat()
                setColor(surface)
            }
            // the popup keeps an 8dp margin around its background for the shadow
            popup.background = InsetDrawable(shape, AndroidUtilities.dp(8f))
            popup.elevation = 0f
        }
    }

    private fun speedLabel(speed: Float): String {
        val tenths = (speed * 10).roundToInt()
        return if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10}.${tenths % 10}×"
    }

    /** Material 3 bottom sheet: current value, right-to-left slider and preset chips */
    private fun showSpeedSheet(context: Context, resourcesProvider: Theme.ResourcesProvider?, onChange: () -> Unit) {
        val accent = Theme.getColor(Theme.key_player_button, resourcesProvider)
        val surface = Theme.getColor(Theme.key_dialogBackground, resourcesProvider)
        val textColor = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider)
        fun text(size: Float, color: Int) = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
            typeface = AndroidUtilities.bold()
            setTextColor(color)
        }

        val value = text(34f, accent)
        val slider = SeekBarView(context, resourcesProvider)
        val chips = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        fun current() = MediaController.getInstance().getPlaybackSpeed(true)
        fun show(speed: Float) {
            value.text = speedLabel(speed)
            for (i in 0 until chips.childCount) {
                val chip = chips.getChildAt(i) as TextView
                val selected = (SPEEDS[i] * 10).roundToInt() == (speed * 10).roundToInt()
                chip.setTextColor(if (selected) surface else accent)
                chip.background = Theme.createSimpleSelectorRoundRectDrawable(
                    AndroidUtilities.dp(12f),
                    if (selected) accent else Theme.multAlpha(accent, 0.16f),
                    Theme.multAlpha(accent, 0.4f),
                )
            }
        }
        fun apply(speed: Float) {
            val rounded = (speed.coerceIn(MIN_SPEED, MAX_SPEED) * 10).roundToInt() / 10f
            if (rounded != current()) {
                MediaController.getInstance().setPlaybackSpeed(true, rounded)
            }
            show(rounded)
            onChange()
        }

        slider.setReportChanges(true)
        // right to left, like the progress bar
        slider.scaleX = -1f
        slider.setDelegate { _, progress -> apply(MIN_SPEED + progress * (MAX_SPEED - MIN_SPEED)) }
        for (speed in SPEEDS) {
            val chip = text(14f, accent).apply {
                text = speedLabel(speed)
                setOnClickListener {
                    apply(speed)
                    slider.setProgress((speed - MIN_SPEED) / (MAX_SPEED - MIN_SPEED), true)
                }
            }
            chips.addView(chip, LayoutHelper.createLinear(0, 40, 1f, 3, 0, 3, 0))
        }
        slider.setProgress(((current() - MIN_SPEED) / (MAX_SPEED - MIN_SPEED)).coerceIn(0f, 1f))
        show(current())

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(16f), AndroidUtilities.dp(16f), AndroidUtilities.dp(20f))
            addView(text(16f, textColor).apply { text = LocaleController.getString(R.string.InuPlaybackSpeed) })
            addView(value, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, 8, 0, 4))
            addView(slider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44))
            addView(chips, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0, 12, 0, 0))
        }
        BottomSheet(context, false, resourcesProvider).apply {
            setCustomView(layout)
            show()
        }
    }

    /** sleep timer and profile entries of the three-dot menu */
    @JvmStatic
    fun addMenuItems(
        options: ItemOptions,
        context: Context,
        resourcesProvider: Theme.ResourcesProvider?,
        inProfile: Boolean,
        addButton: View?,
        removeButton: View?,
    ) {
        options.add(R.drawable.msg_recent, sleepLabel()) {
            options.dismiss()
            showSleepDialog(context, resourcesProvider) {}
        }
        // the hidden stock buttons still carry the actions
        val button = if (inProfile) removeButton else addButton
        if (button != null) {
            val label = if (inProfile) R.string.AudioRemoveFromProfile else R.string.AudioAddToProfile
            val icon = if (inProfile) R.drawable.msg_delete else R.drawable.msg_openprofile
            options.add(icon, LocaleController.getString(label)) {
                options.dismiss()
                button.performClick()
            }
        }
    }
}
