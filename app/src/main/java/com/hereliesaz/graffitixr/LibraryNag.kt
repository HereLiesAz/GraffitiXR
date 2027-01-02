package com.hereliesaz.graffitixr

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.components.GxrButton
import com.hereliesaz.graffitixr.design.components.GxrButtonKind
import com.hereliesaz.graffitixr.design.components.LocalPhoneTurn
import com.hereliesaz.graffitixr.design.components.LocalUiTurn
import com.hereliesaz.graffitixr.design.components.TurnedWhole
import com.hereliesaz.graffitixr.design.help.HelpCard
import com.hereliesaz.graffitixr.design.help.HelpToggle
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.help.LocalHelp
import com.hereliesaz.graffitixr.design.theme.GxrConveyTheme
import java.time.LocalDate

/**
 * The library screen's bottom sheet: a free app and/or a review ask, side by side. Neither depends on the
 * other, and the wording must never say it does: Play forbids giving anything for a rating.
 */
enum class Nag { GIFT, RATE }

object LibraryNag {
    private const val WEEK = 7L

    /** What the sheet holds today: nothing within a week of the last one. Days are epoch days. */
    internal fun due(giftOffered: Boolean, rateOffered: Boolean, today: Long, shownDay: Long?, rated: Boolean): Set<Nag> {
        if (shownDay != null && today - shownDay < WEEK) return emptySet()
        return buildSet {
            if (giftOffered) add(Nag.GIFT)
            if (rateOffered && !rated) add(Nag.RATE)
        }
    }
}

private const val PREFS = "library_nag"
private const val SHOWN_DAY = "shown_day"
private const val RATED = "rated"
private const val NONE_LEFT = "none_left"

/** The server's answer to a claim: once the codes run out the sheet stops offering, until one is handed out. */
internal fun noteCodesLeft(context: Context, left: Boolean) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(NONE_LEFT, !left) }

/** Shown over the library screen. [hasProject] gates the review ask until there is work to judge. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryNagSheet(hasProject: Boolean, onClaim: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var showing by remember { mutableStateOf(emptySet<Nag>()) }
    // The activity outlives the day, so each return to the foreground asks again.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    // Asked again when the projects arrive, which is after the first frame.
    LaunchedEffect(hasProject, resumes) {
        if (showing.isNotEmpty()) return@LaunchedEffect
        val today = LocalDate.now().toEpochDay()
        val due = LibraryNag.due(
            giftOffered = PromoClaim.available(context) && !prefs.getBoolean(NONE_LEFT, false),
            rateOffered = hasProject && StencilArtistLink.installerOf(context) == StencilArtistLink.PLAY_INSTALLER,
            today = today,
            shownDay = if (prefs.contains(SHOWN_DAY)) prefs.getLong(SHOWN_DAY, 0) else null,
            rated = prefs.getBoolean(RATED, false),
        )
        if (due.isEmpty()) return@LaunchedEffect
        prefs.edit { putLong(SHOWN_DAY, today) }
        showing = due
    }
    if (showing.isEmpty()) return
    val help = LocalHelp.current
    ModalBottomSheet(onDismissRequest = { showing = emptySet() }) {
        GxrConveyTheme {
            // A window of its own: it turns by how the phone is held.
            CompositionLocalProvider(LocalUiTurn provides LocalPhoneTurn.current) {
                TurnedWhole {
                    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            stringResource(
                                when {
                                    showing.size > 1 -> DesignR.string.nag_both
                                    Nag.GIFT in showing -> DesignR.string.promo_popup
                                    else -> DesignR.string.rate_ask
                                },
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        // The sheet is its own window, over the screen's help toggle and card: it brings its own.
                        HelpCard(help)
                        // Each action takes only itself away, so the other is still there to take.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (Nag.RATE in showing) {
                                GxrButton(
                                    text = stringResource(DesignR.string.rate_yes),
                                    help = HelpTopic.WEB_LINK,
                                    kind = GxrButtonKind.Primary,
                                    onClick = {
                                        showing = showing - Nag.RATE
                                        prefs.edit { putBoolean(RATED, true) }
                                        openListing(context)
                                    },
                                )
                            }
                            if (Nag.GIFT in showing) {
                                GxrButton(
                                    text = stringResource(DesignR.string.promo_popup_claim),
                                    help = HelpTopic.WEB_LINK,
                                    kind = GxrButtonKind.Primary,
                                    onClick = {
                                        showing = showing - Nag.GIFT
                                        onClaim()
                                    },
                                )
                            }
                            GxrButton(
                                text = stringResource(DesignR.string.promo_popup_later),
                                help = HelpTopic.CLOSE,
                                onClick = { showing = emptySet() },
                            )
                            HelpToggle(help)
                        }
                    }
                }
            }
        }
    }
}

private fun openListing(context: Context) {
    val listing = "https://play.google.com/store/apps/details?id=${context.packageName}".toUri()
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, listing).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
