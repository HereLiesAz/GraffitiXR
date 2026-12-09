package com.hereliesaz.graffitixr.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hereliesaz.aznavrail.AzButton
import com.hereliesaz.aznavrail.model.AzButtonShape
import com.hereliesaz.graffitixr.design.R as DesignR

/**
 * First-run step one: show the scribble and wait while the user copies it onto their wall.
 *
 * Drawn over the live camera view (the layer below stays mounted), not on a solid ground: the marks
 * are copied onto the real surface, so they are seen against it. Nothing here needs a tracked plane
 * or an anchor; detection happens afterwards, as its own step, once there is something drawn.
 *
 * The scribble fills the biggest box of its own shape (the artwork's, see [ScribbleFit]) that fits the
 * screen, which is what makes it big enough to copy at arm's length.
 *
 * [onSkip] is not optional garnish. This screen is opaque and mounted ahead of everything else in its
 * layer, so without a way out the marks would be a toll gate on reaching the app at all — and they are
 * only ever a teaching aid for the sixty-second walkthrough.
 */
@Composable
fun ScribbleDrawScreen(
    scribble: Scribble,
    title: String,
    hint: String,
    doneLabel: String,
    skipLabel: String,
    onDrawn: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxSize()
            // Over the live camera, never a solid ground: the marks are placed against the real surface they
            // are copied onto. Only a light scrim, so the title and buttons stay legible on any wall.
            .background(Color.Black.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )

            // The scribble's own shape, which is the artwork's: it is drawn at its aspect ratio, as big as
            // fits, so the generator's normalized layout is not stretched and a wide mural is not asked
            // to be copied as a square block.
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                // Only the marks, never the picture: they are drawn on the wall or canvas, not on the image.
                ScribbleView(
                    scribble = scribble,
                    modifier = Modifier.aspectRatio(scribble.aspect),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = hint,
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                com.hereliesaz.graffitixr.design.components.GxrButton(text = doneLabel, onClick = onDrawn, kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary)
                Text(
                    text = skipLabel,
                    color = Color.White.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onSkip)
                        .padding(vertical = 8.dp),
                )
            }
        }
    }
}

