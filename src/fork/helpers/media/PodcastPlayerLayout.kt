package desu.inugram.helpers.media

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.ActionBar.SimpleTextView

/**
 * Rearranges the stock player for podcasts: large cover on the right, texts and a
 * right-to-left progress bar beside it. [apply] with `false` restores the stock values.
 */
object PodcastPlayerLayout {
    private const val COVER = 112
    private const val BESIDE_COVER = COVER + 20
    private const val PLAY_WIDTH = 104f
    private const val PLAY_HEIGHT = 64f
    private const val SIDE_SIZE = 56f

    @JvmStatic
    fun apply(
        active: Boolean,
        resourcesProvider: Theme.ResourcesProvider?,
        cover: ViewGroup,
        title: ViewGroup,
        author: ViewGroup,
        seekBar: View,
        progress: View,
        time: SimpleTextView,
        duration: View,
        buttons: View,
        play: ImageView,
        previous: ImageView,
        next: ImageView,
    ) {
        cover.params {
            width = dp(if (active) COVER.toFloat() else 44f)
            height = width
            topMargin = dp(if (active) 18f else 20f)
        }
        val radius = dp(if (active) 14f else 4f)
        for (i in 0 until cover.childCount) (cover.getChildAt(i) as? BackupImageView)?.setRoundRadius(radius)
        cover.background = if (active) placeholder(cover.context, resourcesProvider) else null

        title.params { rightMargin = dp(if (active) BESIDE_COVER + 8f else 20f) }
        author.params { rightMargin = dp(if (active) BESIDE_COVER + 8f else 20f) }
        for (switcher in arrayOf(title, author)) {
            for (i in 0 until switcher.childCount) {
                (switcher.getChildAt(i) as? TextView)?.gravity = if (active) Gravity.RIGHT else Gravity.LEFT
            }
        }

        seekBar.params { rightMargin = dp(if (active) BESIDE_COVER - 6f else 5f) }
        progress.params { rightMargin = dp(if (active) BESIDE_COVER + 10f else 21f) }
        // mirrored views also mirror their touches, so dragging follows the finger
        seekBar.scaleX = if (active) -1f else 1f
        progress.scaleX = seekBar.scaleX

        // elapsed time starts on the right, where the bar starts
        time.setGravity(if (active) Gravity.RIGHT else Gravity.LEFT)
        time.params {
            gravity = Gravity.TOP or if (active) Gravity.RIGHT else Gravity.LEFT
            leftMargin = if (active) 0 else dp(20f)
            rightMargin = if (active) dp(BESIDE_COVER + 8f) else 0
        }
        duration.params {
            gravity = Gravity.TOP or if (active) Gravity.LEFT else Gravity.RIGHT
            leftMargin = if (active) dp(20f) else 0
            rightMargin = if (active) 0 else dp(20f)
        }

        buttons.params { topMargin = dp(if (active) 134f else 111f) }
        play.scaleX = if (active) -1f else 1f
        styleButtons(active, resourcesProvider, play, previous, next)
    }

    /** Material 3: a filled pill for play, tonal circles beside it */
    private fun styleButtons(
        active: Boolean,
        resourcesProvider: Theme.ResourcesProvider?,
        play: ImageView,
        previous: ImageView,
        next: ImageView,
    ) {
        val primary = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider)
        val ripple = Theme.getColor(Theme.key_listSelector, resourcesProvider)

        play.params {
            width = dp(if (active) PLAY_WIDTH else 48f)
            height = dp(if (active) PLAY_HEIGHT else 48f)
        }
        if (active) {
            play.background = Theme.createSimpleSelectorRoundRectDrawable(
                dp(PLAY_HEIGHT / 2), primary, Theme.blendOver(primary, ripple),
            )
            play.setColorFilter(Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider), PorterDuff.Mode.SRC_IN)
        } else {
            play.background = Theme.createSelectorDrawable(ripple, 1, dp(24f))
            play.setColorFilter(Theme.getColor(Theme.key_player_button, resourcesProvider), PorterDuff.Mode.MULTIPLY)
        }

        val tonal = Theme.multAlpha(primary, 0.18f)
        for (button in arrayOf(previous, next)) {
            button.params {
                width = dp(if (active) SIDE_SIZE else 48f)
                height = width
            }
            if (active) {
                button.background = Theme.createSimpleSelectorRoundRectDrawable(
                    dp(SIDE_SIZE / 2), tonal, Theme.blendOver(tonal, ripple),
                )
                button.setColorFilter(primary, PorterDuff.Mode.SRC_IN)
            } else {
                button.background = Theme.createSelectorDrawable(ripple, 1, dp(22f))
                button.clearColorFilter()
            }
        }
        // in the right-to-left row "next" sits on the left, so the arrows swap direction
        previous.rotation = if (active) 180f else 0f
        next.rotation = if (active) 0f else 180f
    }

    /** repeat, next, play, previous, options */
    @JvmStatic
    fun layoutButtons(buttons: Array<View>, width: Int) {
        val (repeat, previous, play, next, options) = buttons
        val used = repeat.measuredWidth + previous.measuredWidth + play.measuredWidth + next.measuredWidth + options.measuredWidth
        val gap = ((width - used - dp(8f)) / 2).coerceIn(0, dp(14f))
        fun place(view: View, left: Int) {
            val top = (dp(66f) - view.measuredHeight) / 2
            view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
        }

        val playLeft = (width - play.measuredWidth) / 2
        val playRight = playLeft + play.measuredWidth
        val nextLeft = playLeft - gap - next.measuredWidth
        val previousRight = playRight + gap + previous.measuredWidth
        place(play, playLeft)
        place(next, nextLeft)
        place(previous, playRight + gap)
        // the outer two are centred in what is left on each side
        place(repeat, maxOf(0, (nextLeft - repeat.measuredWidth) / 2))
        place(options, minOf(width - options.measuredWidth, previousRight + (width - previousRight - options.measuredWidth) / 2))
    }

    private inline fun View.params(change: FrameLayout.LayoutParams.() -> Unit) {
        val params = layoutParams as FrameLayout.LayoutParams
        params.change()
        layoutParams = params
    }

    /** shown behind the artwork, visible when a file has none */
    private fun placeholder(context: Context, resourcesProvider: Theme.ResourcesProvider?): LayerDrawable {
        val accent = Theme.getColor(Theme.key_player_button, resourcesProvider)
        val box = GradientDrawable().apply {
            cornerRadius = dp(14f).toFloat()
            setColor(Theme.multAlpha(accent, 0.16f))
        }
        val note = context.getDrawable(R.drawable.msg_filled_data_music)!!.mutate()
        note.setColorFilter(accent, PorterDuff.Mode.SRC_IN)
        val layers = LayerDrawable(arrayOf(box, note))
        layers.setLayerInset(1, dp(36f), dp(36f), dp(36f), dp(36f))
        return layers
    }
}
