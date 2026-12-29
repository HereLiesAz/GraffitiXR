package com.hereliesaz.graffitixr.onboarding

import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * First-run step one: show the scribble and wait while the user copies it onto their wall.
 *
 * The host mounts only the camera preview beneath this screen, never the artwork renderer. The marks
 * are copied onto the real surface; nothing here needs a tracked plane or an anchor. Detection follows.
 * A null [scribble] means layout is pending or camera permission is absent: only Skip is offered.
 *
 * The scribble fills the biggest box of its own shape (the artwork's, see [ScribbleFit]) that fits the
 * screen, which is what makes it big enough to copy at arm's length.
 *
 * [onSkip] stays available even while layout is pending or the camera is unavailable; the walkthrough
 * is a teaching aid, not a prerequisite for using the editor.
 */
@Composable
fun ScribbleDrawScreen(
    scribble: Scribble?,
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
            if (scribble != null) {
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

            } else {
                Spacer(Modifier.weight(1f))
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (scribble != null) {
                    Text(
                        text = hint,
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    com.hereliesaz.graffitixr.design.components.GxrButton(help = HelpTopic.DRAWN, text = doneLabel, onClick = onDrawn, kind = com.hereliesaz.graffitixr.design.components.GxrButtonKind.Primary)
                }
                Text(
                    text = skipLabel,
                    color = Color.White.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .helped(com.hereliesaz.graffitixr.design.help.HelpTopic.SKIP)
                        .clickable(onClick = onSkip)
                        .padding(vertical = 8.dp),
                )
            }
        }
    }
}

