package dev.canvasmirror.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Greys only: any hue near the canvas would shift how its colours look.
 *
 * Importance is told by brightness and never by outlines: what to do next is [Ink] with dark, strong
 * words, other choices are [Raised], and what is rarely needed is words alone. Everything is rounded.
 */
object Look {
    val Ground = Color(0xFF171717)
    val Panel = Color(0xFF232323)
    /** Fields and buttons. */
    val Raised = Color(0xFF2E2E2E)
    val Line = Color(0xFF454545)
    /** Words that should not be noticed unless looked for. */
    val Dim = Color(0xFF808080)
    val Quiet = Color(0xFFABABAB)
    val Ink = Color(0xFFF2F2F2)

    /** Only on the connect screen, where there is no canvas to disturb. */
    val Alert = Color(0xFFF2A58E)

    val Card = RoundedCornerShape(18.dp)
    val Control = RoundedCornerShape(14.dp)

    val Title = TextStyle(color = Ink, fontSize = 26.sp, lineHeight = 34.sp)
    val Body = TextStyle(color = Quiet, fontSize = 15.sp, lineHeight = 23.sp)
    val Found = TextStyle(color = Ground, fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val Label = TextStyle(color = Ink, fontSize = 15.sp, lineHeight = 20.sp)
    val Strong = TextStyle(color = Ground, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
    val Small = TextStyle(color = Quiet, fontSize = 12.sp, lineHeight = 17.sp, fontFeatureSettings = "tnum")
}

@Composable
fun Words(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style, overflow = TextOverflow.Ellipsis, maxLines = maxLines)
