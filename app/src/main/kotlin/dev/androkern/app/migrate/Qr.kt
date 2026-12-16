package dev.androkern.app.migrate

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR matrix for [text] (zxing core, Apache-2.0). Quiet zone is added by the renderer. */
object QrEncoder {
    fun matrix(text: String): Array<BooleanArray> {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))
        return Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
    }
}

/** Always black on white with a quiet zone, whatever the theme: scanners need the contrast. */
@Composable
fun QrImage(text: String, size: Dp, modifier: Modifier = Modifier) {
    val m = remember(text) { QrEncoder.matrix(text) }
    val n = m.size
    Canvas(modifier.size(size).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp).semantics { contentDescription = "QR code for pairing" }) {
        val cell = this.size.width / n
        for (y in 0 until n) for (x in 0 until n) if (m[y][x]) drawRect(Color(0xFF0E1116), Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

/**
 * Scanning the QR code needs the camera (CameraX plus ML Kit or zxing decoding), which is out of scope for this phase.
 * The screens depend on this interface only; [NoScanner] reports that scanning is unavailable, so the UI offers the
 * typed code, which is the working path. A camera implementation plugs in without touching the flow.
 */
interface QrScanner {
    val available: Boolean
    /** Starts scanning; calls [onResult] once with the decoded text. */
    fun scan(onResult: (String) -> Unit)
}

object NoScanner : QrScanner {
    override val available = false
    override fun scan(onResult: (String) -> Unit) {}
}
