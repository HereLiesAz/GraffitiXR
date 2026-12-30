package com.hereliesaz.graffitixr.ui.coop

import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.Image
import com.hereliesaz.graffitixr.CoachMotion
import com.hereliesaz.graffitixr.MotionCoach
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.hereliesaz.graffitixr.design.components.GxrButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import android.graphics.Color as AColor

@Composable
fun CoopHostQrOverlay(
    qrPayload: String,
    onStopSharing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Generate the QR off the main thread — a 512x512 per-pixel encode + fill janks composition.
    val bitmap by produceState<Bitmap?>(initialValue = null, qrPayload) {
        value = withContext(Dispatchers.Default) { qrPayload.toQrBitmap(size = 512) }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        // A short screen (landscape) keeps the code and Stop sharing: no figure, and it scrolls.
        val roomForFigure = maxHeight >= 600.dp
        // Read here: inside the Column, BoxWithConstraints is no longer an implicit receiver.
        val codeMaxWidth = maxWidth
        val codeMaxHeight = maxHeight * 0.7f
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_scan_to_join), color = Color.White)
            // Turn the screen to the other phone (MotionCoach.kt).
            if (roomForFigure) MotionCoach(CoachMotion.SHOW, figure = 96.dp)
            bitmap?.let {
                // Never taller than the screen: a code that is partly off it cannot be scanned.
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = "link QR",
                    modifier = Modifier.sizeIn(maxWidth = codeMaxWidth, maxHeight = codeMaxHeight),
                )
            }
            GxrButton(help = HelpTopic.STOP_SHARING, text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_stop_sharing), onClick = onStopSharing)
        }
    }
}

private fun String.toQrBitmap(size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(this, BarcodeFormat.QR_CODE, size, size)
    // One bulk setPixels beats size*size individual setPixel calls (262k for 512) by a wide margin.
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            pixels[row + x] = if (matrix[x, y]) AColor.BLACK else AColor.WHITE
        }
    }
    return Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565).apply {
        setPixels(pixels, 0, size, 0, 0, size, size)
    }
}
