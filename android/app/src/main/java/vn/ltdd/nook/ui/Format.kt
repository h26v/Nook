package vn.ltdd.nook.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import vn.ltdd.nook.R
import vn.ltdd.nook.data.Conversation
import vn.ltdd.nook.data.MessageBody
import vn.ltdd.nook.data.User
import java.text.SimpleDateFormat
import java.util.TimeZone
import java.util.Date
import java.util.Locale

object Format {
    fun dayKey(millis: Long): Long = dayIndex(millis)

    /** Day separator label in chat: "Today", "Yesterday" or "Monday, 03/11". */
    fun dayLabel(millis: Long, today: String, yesterday: String, now: Long = System.currentTimeMillis()): String =
        when (dayIndex(now) - dayIndex(millis)) {
            0L -> today
            1L -> yesterday
            else -> SimpleDateFormat("EEEE, dd/MM", Locale.getDefault()).format(Date(millis))
        }

    /** Days since epoch in the device time zone, to compare days correctly even across New Year. */
    private fun dayIndex(millis: Long): Long =
        Math.floorDiv(millis + TimeZone.getDefault().getOffset(millis), 86_400_000L)

    /** Today: "14:05"; yesterday: [yesterday]; this week: short weekday; older: "03/11". */
    fun relativeTime(millis: Long, yesterday: String, now: Long = System.currentTimeMillis()): String {
        val diffDays = dayIndex(now) - dayIndex(millis)
        val locale = Locale.getDefault()
        return when {
            diffDays <= 0L -> SimpleDateFormat("HH:mm", locale).format(Date(millis))
            diffDays == 1L -> yesterday
            diffDays < 7L -> SimpleDateFormat("EEE", locale).format(Date(millis))
            else -> SimpleDateFormat("dd/MM", locale).format(Date(millis))
        }
    }

    /** For the call history, where the time matters on any day: "14:05", "Yesterday 14:05", "03/11 14:05". */
    fun dayAndTime(millis: Long, yesterday: String, now: Long = System.currentTimeMillis()): String =
        if (dayIndex(now) <= dayIndex(millis)) clock(millis) else "${relativeTime(millis, yesterday, now)} ${clock(millis)}"

    fun clock(millis: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    fun duration(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

    fun fileSize(bytes: Long): String = when {
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000 -> "%d KB".format(bytes / 1_000)
        else -> "$bytes B"
    }
}

fun Conversation.title(users: Map<String, User>, meId: String): String =
    if (isGroup) title else users[memberIds.firstOrNull { it != meId }]?.name ?: "?"

fun Conversation.members(users: Map<String, User>, meId: String): List<User> =
    memberIds.filter { it != meId }.mapNotNull { users[it] }

@Composable
fun MessageBody.previewText(): String = when (this) {
    is MessageBody.Text -> text
    is MessageBody.Photo -> caption.ifEmpty { stringResource(R.string.preview_photo) }
    is MessageBody.FileDoc -> fileName
    is MessageBody.Voice -> "${stringResource(R.string.preview_voice)} · ${Format.duration(seconds)}"
    MessageBody.Recalled -> stringResource(R.string.message_recalled)
}
