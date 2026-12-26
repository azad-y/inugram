package desu.inugram.helpers.chat

import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.translate.TranslateHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory

enum class SwipeAction(val value: Int, private val labelRes: Int, val icon: Int) {
    REPLY(0, R.string.Reply, 0),
    SELECT(1, R.string.Select, R.drawable.msg_select),
    SAVE(2, R.string.Save, R.drawable.msg_saved),
    FORWARD(3, R.string.Forward, R.drawable.msg_forward),
    COPY(4, R.string.Copy, R.drawable.msg_copy),
    TRANSLATE(5, R.string.TranslateMessage, R.drawable.msg_translate),
    EDIT(6, R.string.Edit, R.drawable.msg_edit),
    DELETE(7, R.string.Delete, R.drawable.msg_delete),
    DETAILS(8, R.string.InuMessageDetails, R.drawable.msg_info),
    NONE(9, R.string.None, 0),
    ;

    fun label(): CharSequence = LocaleController.getString(labelRes)

    companion object {
        fun current(): SwipeAction = entries.firstOrNull { it.value == InuConfig.MESSAGE_SWIPE_ACTION.value } ?: REPLY
    }
}

/** what swiping a message to the left does; [SwipeAction.REPLY] leaves stock in charge */
object SwipeActionHelper {
    @JvmStatic
    fun isDisabled(): Boolean = SwipeAction.current() == SwipeAction.NONE

    /** the icon shown under the swiped message */
    @JvmStatic
    fun icon(activity: ChatActivity, replyIcon: Drawable): Drawable {
        val res = SwipeAction.current().icon
        val context = activity.context
        if (res == 0 || context == null) return replyIcon
        val drawable = context.resources.getDrawable(res).mutate()
        drawable.colorFilter = PorterDuffColorFilter(
            Theme.getColor(Theme.key_chat_serviceIcon, activity.resourceProvider),
            PorterDuff.Mode.SRC_IN,
        )
        return drawable
    }

    /** true when the swipe was handled here and stock must not reply */
    @JvmStatic
    fun onSwipe(activity: ChatActivity, view: View?): Boolean {
        val action = SwipeAction.current()
        // service messages (wallet transfers) keep the stock swipe-to-reply
        if (action == SwipeAction.REPLY || view !is ChatMessageCell) return false
        val message = view.primaryMessageObject ?: return true

        if (action == SwipeAction.SELECT) {
            // the same entry point as a long press; once selecting, a swipe toggles the row
            if (activity.actionBar.isActionModeShowed) {
                activity.processRowSelect(view, false, 0f, 0f)
            } else {
                activity.createMenu(view, false, true, 0f, 0f, true)
            }
            return true
        }

        val option = menuOption(action, message) ?: return true
        DoubleTapActionHelper.setSelection(activity, message)
        val options = ArrayList<Int>()
        activity.fillMessageMenu(message, ArrayList<Int>(), ArrayList<CharSequence>(), options)
        if (option in options) {
            activity.processSelectedOption(option)
        } else {
            DoubleTapActionHelper.clearSelection(activity)
            BulletinFactory.of(activity)
                .createErrorBulletin(LocaleController.getString(R.string.InuSwipeActionUnavailable))
                .show()
        }
        return true
    }

    private fun menuOption(action: SwipeAction, message: MessageObject): Int? = when (action) {
        SwipeAction.SAVE -> ChatHelper.OPTION_SAVE
        SwipeAction.FORWARD -> ChatActivity.OPTION_FORWARD
        SwipeAction.COPY -> ChatActivity.OPTION_COPY
        SwipeAction.TRANSLATE ->
            if (TranslateHelper.isManualTranslated(message)) ChatHelper.OPTION_TRANSLATE_REVERT else ChatActivity.OPTION_TRANSLATE
        SwipeAction.EDIT -> ChatActivity.OPTION_EDIT
        SwipeAction.DELETE -> ChatActivity.OPTION_DELETE
        SwipeAction.DETAILS -> ChatHelper.OPTION_DETAILS
        SwipeAction.REPLY, SwipeAction.SELECT, SwipeAction.NONE -> null
    }
}
