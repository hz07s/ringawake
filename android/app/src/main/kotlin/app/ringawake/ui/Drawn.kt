package app.ringawake.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ringawake.logic.Look
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Always black on white, also in the dark: that is how every camera reads it. Made here, without any service. */
@Composable
fun QrCode(text: String, description: String, modifier: Modifier = Modifier) {
    val cells = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)) }
    Box(
        modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(20.dp)
            .semantics { contentDescription = description; role = Role.Image },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Whole pixels, so that no line shows between two squares.
            val side = (size.minDimension / cells.width).toInt().coerceAtLeast(1).toFloat()
            val start = (size.minDimension - side * cells.width) / 2
            for (y in 0 until cells.height) {
                var x = 0
                while (x < cells.width) {
                    val from = x
                    while (x < cells.width && cells[x, y]) x++
                    if (x > from) drawRect(Color.Black, Offset(start + from * side, start + y * side), Size((x - from) * side, side)) else x++
                }
            }
        }
    }
}

/** The one being woken up, with a halo of the color of what is happening. It only moves while it rings. */
@Composable
fun Halo(name: String, color: Int, look: Look, moves: Boolean, modifier: Modifier = Modifier) {
    val soft = palette.soft(look)
    Box(modifier.size(140.dp), contentAlignment = Alignment.Center) {
        if (moves) {
            val beat by rememberInfiniteTransition(label = "ringing").animateFloat(.88f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "halo")
            Box(Modifier.size(138.dp).graphicsLayer { scaleX = beat; scaleY = beat; alpha = .6f }.clip(CircleShape).background(soft))
        }
        Box(Modifier.size(118.dp).clip(CircleShape).background(soft))
        Avatar(name, color, 92.dp)
    }
}

/** The hours of the day in which something is allowed. The text of above says the same. */
@Composable
fun DayBar(startMin: Int, endMin: Int, modifier: Modifier = Modifier) {
    val on = palette.accent
    val off = palette.well
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val round = CornerRadius(size.height / 2)
        fun bar(from: Int, to: Int, color: Color) = drawRoundRect(color, Offset(size.width * from / 1440f, 0f), Size(size.width * (to - from) / 1440f, size.height), round)
        bar(0, 1440, off)
        if (startMin < endMin) bar(startMin, endMin, on) else {
            bar(0, endMin, on)
            bar(startMin, 1440, on)
        }
    }
}
