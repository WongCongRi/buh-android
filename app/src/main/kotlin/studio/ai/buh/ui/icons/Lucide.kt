package studio.ai.buh.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The web app uses lucide-react (24x24, stroke 2, round caps/joins, no fill).
 * These are the same path definitions so icons match the screenshots.
 * Icon tint is applied by the Icon composable, so the stroke colour here is irrelevant.
 */
object Lucide {
    private fun circle(cx: Float, cy: Float, r: Float) =
        "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

    private fun rect(x: Float, y: Float, w: Float, h: Float, rx: Float): String {
        val iw = w - 2 * rx
        val ih = h - 2 * rx
        return "M${x + rx} ${y}h${iw}a$rx $rx 0 0 1 $rx ${rx}v${ih}a$rx $rx 0 0 1 ${-rx} ${rx}" +
            "h${-iw}a$rx $rx 0 0 1 ${-rx} ${-rx}v${-ih}a$rx $rx 0 0 1 $rx ${-rx}z"
    }

    fun build(name: String, paths: List<String>, strokeWidth: Float = 2f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (d in paths) {
                addPath(
                    pathData = addPathNodes(d),
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = strokeWidth,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    private val dashboardPaths = listOf(rect(3f, 3f, 7f, 9f, 1f), rect(14f, 3f, 7f, 5f, 1f), rect(14f, 12f, 7f, 9f, 1f), rect(3f, 16f, 7f, 5f, 1f))
    private val helpPaths = listOf(circle(12f, 12f, 10f), "M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3", "M12 17h.01")

    val LayoutDashboard = build("LayoutDashboard", dashboardPaths)
    val Inbox = build(
        "Inbox",
        listOf(
            "M22 12h-6l-2 3h-4l-2-3H2",
            "M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z",
        ),
    )
    val SquareCheckBig = build(
        "SquareCheckBig",
        listOf("M21 10.5V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h12.5", "m9 11 3 3L22 4"),
    )
    val CircleHelp = build("CircleHelp", helpPaths)

    /** Lookup tab uses a thinner stroke: 1.9 in the bottom bar, 1.85 in the rail. */
    val CircleHelpBar = build("CircleHelpBar", helpPaths, 1.9f)
    val CircleHelpRail = build("CircleHelpRail", helpPaths, 1.85f)

    val FileText = build(
        "FileText",
        listOf(
            "M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z",
            "M14 2v4a2 2 0 0 0 2 2h4",
            "M10 9H8",
            "M16 13H8",
            "M16 17H8",
        ),
    )
    val Settings = build(
        "Settings",
        listOf(
            "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
            circle(12f, 12f, 3f),
        ),
    )
    val Search = build("Search", listOf(circle(11f, 11f, 8f), "m21 21-4.3-4.3"))
    val Plus = build("Plus", listOf("M5 12h14", "M12 5v14"))
    val ChevronRight = build("ChevronRight", listOf("m9 18 6-6-6-6"))
    val ChevronLeft = build("ChevronLeft", listOf("m15 18-6-6 6-6"))
    val ChevronDown = build("ChevronDown", listOf("m6 9 6 6 6-6"))
    val Bell = build("Bell", listOf("M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9", "M10.3 21a1.94 1.94 0 0 0 3.4 0"))
    val Repeat = build("Repeat", listOf("m17 2 4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "m7 22-4-4 4-4", "M21 13v1a4 4 0 0 1-4 4H3"))
    val CalendarPlus = build(
        "CalendarPlus",
        listOf("M8 2v4", "M16 2v4", "M21 13V6a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h8", "M3 10h18", "M16 19h6", "M19 16v6"),
    )
    val Calendar = build("Calendar", listOf("M8 2v4", "M16 2v4", rect(3f, 4f, 18f, 18f, 2f), "M3 10h18"))
    val Clock = build("Clock", listOf(circle(12f, 12f, 10f), "M12 6v6l4 2"))
    val Trash2 = build(
        "Trash2",
        listOf("M3 6h18", "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6", "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2", "M10 11v6", "M14 11v6"),
    )
    val X = build("X", listOf("M18 6 6 18", "m6 6 12 12"))
    val ExternalLink = build("ExternalLink", listOf("M15 3h6v6", "M10 14 21 3", "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"))
    val Send = build(
        "Send",
        listOf("M14.536 21.686a.5.5 0 0 0 .937-.024l6.5-19a.496.496 0 0 0-.635-.635l-19 6.5a.5.5 0 0 0-.024.937l7.93 3.18a2 2 0 0 1 1.112 1.11z", "m21.854 2.147-10.94 10.939"),
    )
    val Loader2 = build("Loader2", listOf("M21 12a9 9 0 1 1-6.219-8.56"))
    val ImageIcon = build("Image", listOf(rect(3f, 3f, 18f, 18f, 2f), circle(9f, 9f, 2f), "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21"))
    val Film = build("Film", listOf(rect(3f, 3f, 18f, 18f, 2f), "M7 3v18", "M3 7.5h4", "M3 12h18", "M3 16.5h4", "M17 3v18", "M17 7.5h4", "M17 16.5h4"))
    val Play = build("Play", listOf("M6 3 20 12 6 21 6 3z"))
    val SquareCheck = build("SquareCheck", listOf(rect(3f, 3f, 18f, 18f, 2f), "m9 12 2 2 4-4"))
    val WifiOff = build(
        "WifiOff",
        listOf("M12 20h.01", "M8.5 16.429a5 5 0 0 1 7 0", "M5 12.859a10 10 0 0 1 5.17-2.69", "M19 12.859a10 10 0 0 0-2.007-1.523", "M2 8.82a15 15 0 0 1 4.177-2.643", "M22 8.82a15 15 0 0 0-11.288-3.764", "m2 2 20 20"),
    )
    val CircleAlert = build("CircleAlert", listOf(circle(12f, 12f, 10f), "M12 8v4", "M12 16h.01"))
    val GripVertical = build(
        "GripVertical",
        listOf(circle(9f, 12f, 1f), circle(9f, 5f, 1f), circle(9f, 19f, 1f), circle(15f, 12f, 1f), circle(15f, 5f, 1f), circle(15f, 19f, 1f)),
    )
    val Pencil = build(
        "Pencil",
        listOf("M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z", "m15 5 4 4"),
    )
    val Check = build("Check", listOf("M20 6 9 17l-5-5"))
    val Minus = build("Minus", listOf("M5 12h14"))
    val ChevronUp = build("ChevronUp", listOf("m18 15-6-6-6 6"))
    val ArrowLeft = build("ArrowLeft", listOf("m12 19-7-7 7-7", "M19 12H5"))
    val ArrowUp = build("ArrowUp", listOf("m5 12 7-7 7 7", "M12 19V5"))
    val ArrowDown = build("ArrowDown", listOf("M12 5v14", "m19 12-7 7-7-7"))
    val ArrowUpDown = build("ArrowUpDown", listOf("m21 16-4 4-4-4", "M17 20V4", "m3 8 4-4 4 4", "M7 4v16"))
    val Pin = build(
        "Pin",
        listOf(
            "M12 17v5",
            "M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z",
        ),
    )
    val Folder = build(
        "Folder",
        listOf("M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"),
    )
    val FolderOpen = build(
        "FolderOpen",
        listOf("m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2"),
    )
    val Heading2 = build("Heading2", listOf("M4 12h8", "M4 18V6", "M12 18V6", "M21 18h-4c0-4 4-3 4-6 0-1.5-2-2.5-4-1"))
    val ListIcon = build("List", listOf("M3 12h.01", "M3 18h.01", "M3 6h.01", "M8 12h13", "M8 18h13", "M8 6h13"))
    val Code2 = build("Code2", listOf("m18 16 4-4-4-4", "m6 8-4 4 4 4", "m14.5 4-5 16"))
}

/**
 * The app's own "b." mark (public/icon.svg, same paths as the launcher/status icons), filled so it can be
 * tinted. The viewport is cropped to the glyph (x 46–466, y 67–445 of the 512 icon), so a size sets the
 * glyph's real height — the Lookup tab sizes it to match the other tabs' icon + label.
 */
const val BUH_MARK_ASPECT = 420f / 378f

val BuhMark: ImageVector = ImageVector.Builder("BuhMark", (20 * BUH_MARK_ASPECT).dp, 20.dp, 420f, 378f).apply {
    addGroup(translationX = -46f, translationY = -67f)
    addPath(
        pathData = addPathNodes(
            "M 46 296.16 V 116.03 A 49.07 48.91 0 0 1 144.15 116.03 V 171.17 C 161.31 159.97 189.74 150.96 215.52 150.96 " +
                "C 297.01 150.96 356.02 213.1 356.02 289.67 C 356.02 374.21 286.93 442.82 201.81 442.82 C 115.8 442.82 46 377.12 46 296.16 Z " +
                "M 140.47 296.09 A 65.94 63.12 0 1 0 272.35 296.09 A 65.94 63.12 0 1 0 140.47 296.09 Z",
        ),
        pathFillType = PathFillType.EvenOdd,
        fill = SolidColor(Color.Black),
    )
    addPath(
        pathData = addPathNodes("M 368.98 397.16 A 48.51 47.72 0 1 0 466 397.16 A 48.51 47.72 0 1 0 368.98 397.16 Z"),
        fill = SolidColor(Color.Black),
    )
    clearGroup()
}.build()
