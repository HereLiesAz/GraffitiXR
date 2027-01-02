package com.hereliesaz.graffitixr

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.Alignment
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
 * The library screen's two bottom sheets. One offers the free app; the other asks for a review. Neither
 * depends on the other: Play forbids giving anything for a rating.
 */
enum class Nag { GIFT, RATE }

object LibraryNag {
    private const val WEEK = 7L

    /**
     * At most one sheet a day, and each at most once a week. When both are due, the one that has waited
     * longer goes, so neither starves the other. Days are epoch days.
     */
    internal fun due(
        giftOffered: Boolean,
        rateOffered: Boolean,
        today: Long,
        giftDay: Long?,
        rateDay: Long?,
        rated: Boolean,
    ): Nag? {
        fun rested(day: Long?) = day == null || today - day >= WEEK
        if (giftDay == today || rateDay == today) return null
        val gift = giftOffered && rested(giftDay)
        val rate = rateOffered && !rated && rested(rateDay)
        return when {
            gift && rate -> if ((rateDay ?: Long.MIN_VALUE) < (giftDay ?: Long.MIN_VALUE)) Nag.RATE else Nag.GIFT
            gift -> Nag.GIFT
            rate -> Nag.RATE
            else -> null
        }
    }
}

private const val PREFS = "library_nag"
private const val GIFT_DAY = "gift_day"
private const val RATE_DAY = "rate_day"
private const val RATED = "rated"
private const val NONE_LEFT = "none_left"

/** The server's answer to a claim: once the codes run out the sheet stops offering, until one is handed out. */
internal fun noteCodesLeft(context: Context, left: Boolean) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(NONE_LEFT, !left) }

/** Shown over the library screen. [hasProject] gates the review ask until there is work to judge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryNagSheet(hasProject: Boolean, onClaim: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var showing by remember { mutableStateOf<Nag?>(null) }
    // The activity outlives the day, so each return to the foreground asks again.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    // Asked again when the projects arrive, which is after the first frame.
    LaunchedEffect(hasProject, resumes) {
        if (showing != null) return@LaunchedEffect
        val today = LocalDate.now().toEpochDay()
        fun day(key: String) = if (prefs.contains(key)) prefs.getLong(key, 0) else null
        val nag = LibraryNag.due(
            giftOffered = PromoClaim.available(context) && !prefs.getBoolean(NONE_LEFT, false),
            rateOffered = hasProject && StencilArtistLink.installerOf(context) == StencilArtistLink.PLAY_INSTALLER,
            today = today,
            giftDay = day(GIFT_DAY),
            rateDay = day(RATE_DAY),
            rated = prefs.getBoolean(RATED, false),
        ) ?: return@LaunchedEffect
        prefs.edit { putLong(if (nag == Nag.GIFT) GIFT_DAY else RATE_DAY, today) }
        showing = nag
    }
    val nag = showing ?: return
    val help = LocalHelp.current
    ModalBottomSheet(onDismissRequest = { showing = null }) {
        GxrConveyTheme {
            // A window of its own: it turns by how the phone is held.
            CompositionLocalProvider(LocalUiTurn provides LocalPhoneTurn.current) {
                TurnedWhole {
                    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            stringResource(if (nag == Nag.GIFT) DesignR.string.promo_popup else DesignR.string.rate_ask),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        // The sheet is its own window, over the screen's help toggle and card: it brings its own.
                        HelpCard(help)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GxrButton(
                                text = stringResource(if (nag == Nag.GIFT) DesignR.string.promo_popup_claim else DesignR.string.rate_yes),
                                help = HelpTopic.WEB_LINK,
                                kind = GxrButtonKind.Primary,
                                onClick = {
                                    showing = null
                                    if (nag == Nag.GIFT) {
                                        onClaim()
                                    } else {
                                        prefs.edit { putBoolean(RATED, true) }
                                        openListing(context)
                                    }
                                },
                            )
                            GxrButton(
                                text = stringResource(if (nag == Nag.GIFT) DesignR.string.promo_popup_later else DesignR.string.rate_later),
                                help = HelpTopic.CLOSE,
                                onClick = { showing = null },
                            )
                            Spacer(Modifier.weight(1f))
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
