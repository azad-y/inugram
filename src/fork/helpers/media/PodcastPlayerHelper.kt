package desu.inugram.helpers.media

import android.app.Dialog
import android.content.Context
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
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AudioPlayerAlert
import org.telegram.ui.Components.LayoutHelper

/** Extra controls of the stock music player for long tracks: skip, sleep timer, per-podcast speed. */
object PodcastPlayerHelper {
    const val CONTROLS_HEIGHT = 40

    // stock keeps the playback position and the speed button from this length on
    private const val MIN_DURATION_SEC = 10 * 60
    const val SKIP_MS = 15_000L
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

    fun skip(deltaMs: Long) {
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

    fun sleepLabel(): String {
        val left = sleepAt - SystemClock.elapsedRealtime()
        if (sleepAt == 0L || left <= 0) return LocaleController.getString(R.string.InuSleepTimer)
        val seconds = (left / 1000).toInt()
        return "${LocaleController.getString(R.string.InuSleepTimer)} ${AndroidUtilities.formatShortDuration(seconds)}"
    }

    fun showSleepDialog(context: Context, resourcesProvider: Theme.ResourcesProvider?, onChange: () -> Unit) {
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

    /** the full-screen player for podcasts, the stock one for everything else */
    @JvmStatic
    fun createPlayer(context: Context, resourcesProvider: Theme.ResourcesProvider?): Dialog =
        if (isActive(MediaController.getInstance().playingMessageObject)) {
            PodcastPlayerDialog(context, resourcesProvider)
        } else {
            AudioPlayerAlert(context, resourcesProvider)
        }

    @JvmStatic
    fun createControls(context: Context, resourcesProvider: Theme.ResourcesProvider?): View {
        fun button(text: CharSequence, description: CharSequence, onClick: () -> Unit) = TextView(context).apply {
            this.text = text
            contentDescription = description
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = AndroidUtilities.bold()
            setTextColor(Theme.getColor(Theme.key_player_button, resourcesProvider))
            background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), 2)
            setOnClickListener { onClick() }
        }

        lateinit var sleep: TextView
        val update = { sleep.text = sleepLabel() }
        sleep = button(sleepLabel(), LocaleController.getString(R.string.InuSleepTimer)) {
            showSleepDialog(context, resourcesProvider, update)
        }
        val ticker = object : Runnable {
            override fun run() {
                update()
                AndroidUtilities.runOnUIThread(this, 1000)
            }
        }

        val back = button("−15", LocaleController.getString(R.string.InuSkipBack)) { skip(-SKIP_MS) }
        val forward = button("+15", LocaleController.getString(R.string.InuSkipForward)) { skip(SKIP_MS) }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            // keep rewind on the left in right-to-left languages, like the stock player
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            visibility = View.GONE
            addView(back, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f))
            addView(sleep, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 2f))
            addView(forward, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f))
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = ticker.run()
                override fun onViewDetachedFromWindow(v: View) = AndroidUtilities.cancelRunOnUIThread(ticker)
            })
        }
    }
}
