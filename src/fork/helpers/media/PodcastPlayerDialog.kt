package desu.inugram.helpers.media

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AudioPlayerAlert
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.LayoutHelper
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-screen player for podcasts. The stock player stays one tap away (list button)
 * for the playlist and the message actions.
 */
class PodcastPlayerDialog(
    context: Context,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : Dialog(context, android.R.style.Theme_Black_NoTitleBar) {

    private val controller get() = MediaController.getInstance()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private lateinit var background: GradientDrawable
    private lateinit var cover: BackupImageView
    private lateinit var placeholder: TextView
    private lateinit var dateView: TextView
    private lateinit var titleView: TextView
    private lateinit var authorView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var elapsedView: TextView
    private lateinit var remainingView: TextView
    private lateinit var speedView: TextView
    private lateinit var playView: PlayPauseView
    private lateinit var volumeBar: SeekBar
    private lateinit var sleepView: TextView

    private var shownMessage: MessageObject? = null
    private var shownCover: Bitmap? = null
    private var tintedCover: Bitmap? = null
    private var shownPaused: Boolean? = null
    private var seeking = false
    private var changingVolume = false

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            if (isShowing) AndroidUtilities.runOnUIThread(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        setContentView(createLayout(), ViewGroup.LayoutParams(-1, -1))
        window?.let {
            it.setLayout(-1, -1)
            it.setBackgroundDrawable(ColorDrawable(DEFAULT_COLOR))
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.statusBarColor = Color.TRANSPARENT
            it.navigationBarColor = Color.TRANSPARENT
            it.volumeControlStream = AudioManager.STREAM_MUSIC
        }
    }

    override fun show() {
        super.show()
        AndroidUtilities.cancelRunOnUIThread(ticker)
        ticker.run()
    }

    override fun onStop() {
        AndroidUtilities.cancelRunOnUIThread(ticker)
        super.onStop()
    }

    private fun label(size: Float, alpha: Int, bold: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        setTextColor(Color.argb(alpha, 255, 255, 255))
        if (bold) typeface = AndroidUtilities.bold()
    }

    private fun circleSelector() = Theme.createSelectorDrawable(0x22ffffff, 1)

    private fun bar() = SeekBar(context).apply {
        progressTintList = ColorStateList.valueOf(0xccffffff.toInt())
        progressBackgroundTintList = ColorStateList.valueOf(0x66ffffff)
        thumbTintList = ColorStateList.valueOf(Color.WHITE)
        splitTrack = false
    }

    private fun createLayout(): View {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, gradient(DEFAULT_COLOR))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // same arrangement in right-to-left languages: time and rewind stay on the left
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = this@PodcastPlayerDialog.background
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val close = label(34f, 160).apply {
            text = "⌄"
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, 0, 0, dp(12f))
            contentDescription = LocaleController.getString(R.string.Close)
            setOnClickListener { dismiss() }
        }
        root.addView(close, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48))

        // square cover, as large as the free space allows
        val coverBox = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val height = MeasureSpec.getSize(heightMeasureSpec)
                val side = maxOf(0, min(width - dp(72f), height - dp(16f)))
                val spec = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
                for (i in 0 until childCount) getChildAt(i).measure(spec, spec)
                setMeasuredDimension(width, height)
            }
        }
        placeholder = label(22f, 200, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(20f), dp(20f), dp(20f), dp(20f))
            background = GradientDrawable().apply {
                setColor(0x22ffffff)
                cornerRadius = dp(14f).toFloat()
            }
        }
        cover = BackupImageView(context).apply { setRoundRadius(dp(14f)) }
        coverBox.addView(placeholder, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        coverBox.addView(cover, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        root.addView(coverBox, LinearLayout.LayoutParams(-1, 0, 1f))

        val info = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        dateView = label(13f, 150, true)
        titleView = label(19f, 255, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        authorView = label(17f, 170).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        for (view in arrayOf(dateView, titleView, authorView)) {
            view.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            view.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            texts.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }
        info.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        val more = label(20f, 255, true).apply {
            text = "⋯"
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x22ffffff)
            }
            contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
            setOnClickListener { openStockPlayer() }
        }
        info.addView(more, LayoutHelper.createLinear(36, 36, Gravity.CENTER_VERTICAL, 12, 0, 0, 0))
        root.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 28, 8, 28, 0))

        seekBar = bar().apply {
            max = SEEK_STEPS
            contentDescription = LocaleController.getString(R.string.InuPodcastPosition)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) shownMessage?.let { showTimes(progress / SEEK_STEPS.toFloat(), it.duration.toInt()) }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    seeking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    seeking = false
                    seekTo(seekBar.progress / SEEK_STEPS.toFloat())
                }
            })
        }
        root.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, 0f, 12, 8, 12, 0))

        val times = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        elapsedView = label(12f, 150)
        remainingView = label(12f, 150).apply { gravity = Gravity.RIGHT }
        times.addView(elapsedView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        times.addView(remainingView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        root.addView(times, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 28, 0, 28, 0))

        // speed | -15 | play | +15 | empty, so that play stays centered
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun addControl(view: View) {
            val cell = FrameLayout(context)
            cell.addView(view, FrameLayout.LayoutParams(dp(64f), dp(64f), Gravity.CENTER))
            controls.addView(cell, LayoutHelper.createLinear(0, 72, 1f))
        }
        speedView = label(22f, 180, true).apply {
            gravity = Gravity.CENTER
            background = circleSelector()
            setOnClickListener { showSpeedMenu(it) }
        }
        addControl(speedView)
        addControl(SkipView(context, forward = false).apply {
            background = circleSelector()
            contentDescription = LocaleController.getString(R.string.InuSkipBack)
            setOnClickListener { PodcastPlayerHelper.skip(-PodcastPlayerHelper.SKIP_MS) }
        })
        playView = PlayPauseView(context).apply {
            background = circleSelector()
            setOnClickListener { togglePlay() }
        }
        addControl(playView)
        addControl(SkipView(context, forward = true).apply {
            background = circleSelector()
            contentDescription = LocaleController.getString(R.string.InuSkipForward)
            setOnClickListener { PodcastPlayerHelper.skip(PodcastPlayerHelper.SKIP_MS) }
        })
        addControl(View(context))
        root.addView(controls, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 12, 12, 12, 0))

        val volume = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        volumeBar = bar().apply {
            max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * VOLUME_SCALE
            contentDescription = LocaleController.getString(R.string.InuPodcastVolume)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    try {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (progress / VOLUME_SCALE.toFloat()).roundToInt(), 0)
                    } catch (e: SecurityException) {
                        // refused while do-not-disturb is on
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    changingVolume = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    changingVolume = false
                }
            })
        }
        volume.addView(label(14f, 200).apply { text = "🔈" })
        volume.addView(volumeBar, LayoutHelper.createLinear(0, 36, 1f))
        volume.addView(label(14f, 200).apply { text = "🔊" })
        root.addView(volume, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 28, 8, 28, 0))

        val bottom = FrameLayout(context)
        sleepView = label(14f, 180, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12f), 0, dp(12f), 0)
            background = Theme.createSelectorDrawable(0x22ffffff, 2)
            setOnClickListener { PodcastPlayerHelper.showSleepDialog(context, resourcesProvider) { refresh() } }
        }
        bottom.addView(sleepView, FrameLayout.LayoutParams(-2, dp(44f), Gravity.LEFT or Gravity.CENTER_VERTICAL))
        val list = label(24f, 200).apply {
            text = "☰"
            gravity = Gravity.CENTER
            background = circleSelector()
            contentDescription = LocaleController.getString(R.string.InuPodcastPlaylist)
            setOnClickListener { openStockPlayer() }
        }
        bottom.addView(list, FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.CENTER))
        root.addView(bottom, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 64, 0f, 16, 4, 16, 8))
        return root
    }

    private fun refresh() {
        val message = controller.playingMessageObject
        if (SharedConfig.appLocked || message == null || !PodcastPlayerHelper.isActive(message)) {
            dismiss()
            return
        }
        val duration = message.duration.toInt()
        if (message !== shownMessage) {
            shownMessage = message
            shownCover = null
            tintedCover = null
            seeking = false
            titleView.text = message.getMusicTitle()
            val author = message.getMusicAuthor(false).orEmpty()
            authorView.text = author
            placeholder.text = author.ifEmpty { message.getMusicTitle() }
            dateView.text = LocaleController.formatDateChat(message.messageOwner.date.toLong())
            background.colors = gradient(DEFAULT_COLOR)
            loadRemoteCover(message)
        }

        // the embedded artwork is only known once the file is downloaded
        val embedded = controller.audioInfo?.cover
        if (embedded != null && embedded !== shownCover) {
            shownCover = embedded
            cover.setImageBitmap(embedded)
        }
        val visible = shownCover ?: cover.imageReceiver.bitmap
        if (visible != null && visible !== tintedCover && !visible.isRecycled) {
            tintedCover = visible
            background.colors = gradient(averageColor(visible))
        }

        val paused = controller.isMessagePaused
        if (paused != shownPaused) {
            val scale = if (paused) 0.75f else 1f
            cover.animate().scaleX(scale).scaleY(scale).setDuration(if (shownPaused == null) 0 else 250).start()
            placeholder.animate().scaleX(scale).scaleY(scale).setDuration(if (shownPaused == null) 0 else 250).start()
            shownPaused = paused
            playView.playing = !paused
            playView.contentDescription =
                LocaleController.getString(if (paused) R.string.AccActionPlay else R.string.AccActionPause)
        }

        if (!seeking) {
            seekBar.progress = (message.audioProgress * SEEK_STEPS).toInt()
            showTimes(message.audioProgress, duration)
        }
        speedView.text = speedLabel(controller.getPlaybackSpeed(true))
        if (!changingVolume) {
            volumeBar.progress = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) * VOLUME_SCALE
        }
        sleepView.text = "☾ " + PodcastPlayerHelper.sleepLabel()
    }

    private fun showTimes(progress: Float, duration: Int) {
        val elapsed = (duration * progress).toInt().coerceIn(0, duration)
        elapsedView.text = AndroidUtilities.formatShortDuration(elapsed)
        remainingView.text = "-" + AndroidUtilities.formatShortDuration(duration - elapsed)
    }

    private fun loadRemoteCover(message: MessageObject) {
        val document = message.document
        var thumb = if (document != null) FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 360) else null
        if (thumb !is TLRPC.TL_photoSize && thumb !is TLRPC.TL_photoSizeProgressive) thumb = null
        val thumbLocation = if (thumb != null) ImageLocation.getForDocument(thumb, document) else null
        val url = message.getArtworkUrl(false)
        cover.setImageDrawable(null)
        if (!url.isNullOrEmpty()) {
            cover.setImage(ImageLocation.getForPath(url), null, thumbLocation, null, null, 0L, 1, message)
        } else if (thumbLocation != null) {
            cover.setImage(null, null, thumbLocation, null, null, 0L, 1, message)
        }
    }

    private fun togglePlay() {
        val message = controller.playingMessageObject ?: return
        if (controller.isMessagePaused) controller.playMessage(message) else controller.pauseMessage(message)
        refresh()
    }

    private fun seekTo(progress: Float) {
        val message = controller.playingMessageObject ?: return
        if (controller.seekToProgress(message, progress)) {
            message.audioProgress = progress
        }
        refresh()
    }

    private fun openStockPlayer() {
        val context = context
        dismiss()
        AudioPlayerAlert(AndroidUtilities.findActivity(context) ?: return, resourcesProvider).show()
    }

    @SuppressLint("SetTextI18n")
    private fun showSpeedMenu(anchor: View) {
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(0, dp(8f), 0, dp(8f))
            background = GradientDrawable().apply {
                setColor(0xf2dce6ea.toInt())
                cornerRadius = dp(16f).toFloat()
            }
        }
        val popup = PopupWindow(menu, dp(200f), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val current = controller.getPlaybackSpeed(true)
        fun item(text: CharSequence, speed: Float) {
            val row = TextView(context).apply {
                this.text = text
                setTextColor(0xff111111.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16f), 0, dp(16f), 0)
                background = Theme.createSelectorDrawable(0x22000000, 2)
                setOnClickListener {
                    controller.setPlaybackSpeed(true, (speed.coerceIn(0.5f, 3f) * 10).roundToInt() / 10f)
                    popup.dismiss()
                    refresh()
                }
            }
            menu.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38))
        }
        for (speed in SPEEDS) {
            val mark = if ((speed * 10).roundToInt() == (current * 10).roundToInt()) "✓" else "    "
            item("$mark  ${speedLabel(speed)}", speed)
        }
        menu.addView(View(context).apply { setBackgroundColor(0x33000000) }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0f, 20, 6, 20, 6))
        item("🐇  " + LocaleController.getString(R.string.InuSpeedFaster), current + 0.1f)
        item("🐢  " + LocaleController.getString(R.string.InuSpeedSlower), current - 0.1f)

        menu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        popup.showAsDropDown(anchor, 0, -anchor.height - menu.measuredHeight)
    }

    /** circular arrow with the number of seconds inside */
    @SuppressLint("ViewConstructor")
    private class SkipView(context: Context, private val forward: Boolean) : View(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2.5f).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = dp(13f).toFloat()
            typeface = Typeface.DEFAULT_BOLD
        }
        private val oval = RectF()
        private val arrow = Path()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = dp(17f).toFloat()
            oval.set(cx - r, cy - r, cx + r, cy + r)

            canvas.save()
            // drawn as the forward icon, mirrored for rewind
            if (!forward) canvas.scale(-1f, 1f, cx, cy)
            canvas.drawArc(oval, -50f, 320f, false, stroke)
            val angle = Math.toRadians(-90.0)
            val x = cx + r * cos(angle).toFloat()
            val y = cy + r * sin(angle).toFloat()
            val size = dp(5f).toFloat()
            arrow.rewind()
            arrow.moveTo(x + size, y)
            arrow.lineTo(x - size * 0.6f, y - size)
            arrow.lineTo(x - size * 0.6f, y + size)
            arrow.close()
            canvas.drawPath(arrow, fill)
            canvas.restore()

            canvas.drawText("15", cx, cy - (fill.ascent() + fill.descent()) / 2, fill)
        }
    }

    private class PlayPauseView(context: Context) : View(context) {
        var playing = false
            set(value) {
                field = value
                invalidate()
            }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val h = dp(18f).toFloat()
            if (playing) {
                val w = dp(9f).toFloat()
                val gap = dp(5f).toFloat()
                val round = dp(2f).toFloat()
                canvas.drawRoundRect(cx - gap - w, cy - h, cx - gap, cy + h, round, round, paint)
                canvas.drawRoundRect(cx + gap, cy - h, cx + gap + w, cy + h, round, round, paint)
            } else {
                path.rewind()
                path.moveTo(cx - h * 0.7f, cy - h)
                path.lineTo(cx + h, cy)
                path.lineTo(cx - h * 0.7f, cy + h)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
    }

    private companion object {
        const val DEFAULT_COLOR = 0xff174a63.toInt()
        const val SEEK_STEPS = 10_000
        const val VOLUME_SCALE = 100
        val SPEEDS = floatArrayOf(0.8f, 1f, 1.3f, 1.5f, 1.8f, 2f)

        fun speedLabel(speed: Float): String {
            val tenths = (speed * 10).roundToInt()
            return if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10}.${tenths % 10}×"
        }

        fun gradient(color: Int): IntArray {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            hsv[2] = hsv[2].coerceIn(0.25f, 0.42f)
            val top = Color.HSVToColor(hsv)
            hsv[2] = 0.16f
            return intArrayOf(top, Color.HSVToColor(hsv))
        }

        fun averageColor(bitmap: Bitmap): Int = try {
            val small = Bitmap.createScaledBitmap(bitmap, 1, 1, true)
            small.getPixel(0, 0) or 0xff000000.toInt()
        } catch (e: Exception) {
            DEFAULT_COLOR
        }
    }
}
