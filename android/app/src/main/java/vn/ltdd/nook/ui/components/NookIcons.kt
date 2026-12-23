package vn.ltdd.nook.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn thin stroke icons (24x24 grid, 1.75 stroke) so the whole app shares one visual language,
 * without depending on the very large material-icons-extended library.
 */
object NookIcons {
    private fun icon(
        name: String,
        vararg paths: String,
        filled: Boolean = false,
        rotate: Float = 0f,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        builder.addGroup(rotate = rotate, pivotX = 12f, pivotY = 12f)
        paths.forEach { data ->
            builder.addPath(
                pathData = addPathNodes(data),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = if (filled) null else SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        builder.clearGroup()
        return builder.build()
    }

    private const val PHONE =
        "M5 4h3l2 5-2.5 1.5a11 11 0 0 0 6 6L15 14l5 2v3a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2z"
    private const val MIC =
        "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z"

    val ArrowLeft = icon("ArrowLeft", "M19 12H5", "M12 19l-7-7 7-7")
    val ArrowUpRight = icon("ArrowUpRight", "M7 17L17 7", "M8 7h9v9")
    val ArrowDownLeft = icon("ArrowDownLeft", "M17 7L7 17", "M16 17H7V8")
    val Search = icon("Search", "M18 11a7 7 0 1 1-14 0a7 7 0 1 1 14 0z", "M20 20l-4.3-4.3")
    val Plus = icon("Plus", "M12 5v14", "M5 12h14")
    val Send = icon("Send", "M21 3L10.5 13.5", "M21 3l-6.5 18-4-7.5-7.5-4z")
    val Image = icon(
        "Image",
        "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z",
        "M21 15l-5-5L5 20",
        "M10 8.5a1.5 1.5 0 1 1-3 0a1.5 1.5 0 1 1 3 0z",
    )
    val File = icon("File", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5")
    val Mic = icon("Mic", MIC, "M19 11a7 7 0 0 1-14 0", "M12 18v3")
    val MicOff = icon("MicOff", MIC, "M19 11a7 7 0 0 1-14 0", "M12 18v3", "M3 3l18 18")
    val Video = icon(
        "Video",
        "M4 6h11a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z",
        "M16 10l5-3v10l-5-3",
    )
    val Phone = icon("Phone", PHONE)
    val PhoneEnd = icon("PhoneEnd", PHONE, rotate = 135f)
    val Chat = icon("Chat", "M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z")
    val Users = icon(
        "Users",
        "M12.5 7.5a3.5 3.5 0 1 1-7 0a3.5 3.5 0 1 1 7 0z",
        "M3 20a6 6 0 0 1 12 0",
        "M16 4.2a3.5 3.5 0 0 1 0 6.6",
        "M18 14.5a6 6 0 0 1 3 5.5",
    )
    val User = icon("User", "M16 8a4 4 0 1 1-8 0a4 4 0 1 1 8 0z", "M4 21a8 8 0 0 1 16 0")
    val Check = icon("Check", "M5 12.5l4.5 4.5L19 7.5")
    val CheckDouble = icon("CheckDouble", "M2 12.5l4.5 4.5L16 7.5", "M11.5 16.5l0.5 0.5 9.5-9.5")
    val Trash = icon("Trash", "M4 7h16", "M9 7V4h6v3", "M6 7l1 13h10l1-13", "M10 11v5", "M14 11v5")
    val Undo = icon("Undo", "M9 14L4 9l5-5", "M4 9h10a6 6 0 0 1 0 12h-3")
    val More = icon("More", "M12.7 5.5a.7.7 0 1 1-1.4 0a.7.7 0 1 1 1.4 0z", "M12.7 12a.7.7 0 1 1-1.4 0a.7.7 0 1 1 1.4 0z", "M12.7 18.5a.7.7 0 1 1-1.4 0a.7.7 0 1 1 1.4 0z")
    val Close = icon("Close", "M6 6l12 12", "M18 6L6 18")
    val Globe = icon(
        "Globe",
        "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z",
        "M3 12h18",
        "M12 3a14 14 0 0 1 0 18",
        "M12 3a14 14 0 0 0 0 18",
    )
    val Bell = icon("Bell", "M6 16v-5a6 6 0 0 1 12 0v5l2 2H4z", "M10 21h4")
    val Lock = icon(
        "Lock",
        "M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1z",
        "M8 11V7a4 4 0 0 1 8 0v4",
    )
    val LogOut = icon("LogOut", "M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4", "M16 17l5-5-5-5", "M21 12H9")
    val Pin = icon("Pin", "M12 17v5", "M9 3h6l-1 6 3 3v2H7v-2l3-3z")
    val Speaker = icon("Speaker", "M4 9h4l5-4v14l-5-4H4z", "M17 9a4 4 0 0 1 0 6", "M19.5 6.5a8 8 0 0 1 0 11")
    val Smile = icon("Smile", "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z", "M8 14.5a4.6 4.6 0 0 0 8 0", "M9 9.3v0.6", "M15 9.3v0.6")
    val Keyboard = icon(
        "Keyboard",
        "M4 6h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z",
        "M7 10h0.01", "M10.3 10h0.01", "M13.7 10h0.01", "M17 10h0.01", "M8 14.3h8",
    )
    val Backspace = icon("Backspace", "M9 5h11a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H9l-6-7z", "M12 9.5l5 5", "M17 9.5l-5 5")
    val SwitchCamera = icon("SwitchCamera", "M4 11.5a8 8 0 0 1 13.7-5.1L20 8.5", "M20 4v4.5h-4.5", "M20 12.5a8 8 0 0 1-13.7 5.1L4 15.5", "M4 20v-4.5h4.5")
    val Camera = icon(
        "Camera",
        "M4 8h3l2-3h6l2 3h3a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1z",
        "M15.5 13.5a3.5 3.5 0 1 1-7 0a3.5 3.5 0 1 1 7 0z",
    )
    val ChevronRight = icon("ChevronRight", "M9 6l6 6-6 6")
    val Edit = icon("Edit", "M4 20h4L19 9l-4-4L4 16z", "M14 6l4 4")
    val Play = icon("Play", "M8 5v14l11-7z", filled = true)
    val Pause = icon("Pause", "M7 5h3.5v14H7z", "M13.5 5H17v14h-3.5z", filled = true)
    val Download = icon("Download", "M12 4v11", "M7 10l5 5 5-5", "M5 20h14")
}
