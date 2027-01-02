package com.hereliesaz.graffitixr

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import com.hereliesaz.graffitixr.design.components.GxrButton
import com.hereliesaz.graffitixr.design.components.GxrButtonKind
import com.hereliesaz.graffitixr.design.help.HelpTopic
import java.time.LocalDate
import com.hereliesaz.graffitixr.design.R as DesignR

/**
 * The library screen's two bottom sheets. One offers the free app; the other asks for a review. Neither
 * depends on the other: Play forbids giving anything for a rating.
 */
enum class Nag { GIFT, RATE }

object LibraryNag {
    private const val WEEK = 7L

    /** At most one sheet a day, and each at most once a week. Days are epoch days. */
    internal fun due(
        giftOffered: Boolean,
        rateOffered: Boolean,
        today: Long,
        giftDay: Long?,
        rateDay: Long?,
        rated: Boolean,
    ): Nag? {
        fun rested(day: Long?) = day == null || today - day >= WEEK
        return when {
            giftDay == today || rateDay == today -> null
            giftOffered && rested(giftDay) -> Nag.GIFT
            rateOffered && !rated && rested(rateDay) -> Nag.RATE
            else -> null
        }
    }
}

private const val PREFS = "library_nag"
private const val GIFT_DAY = "gift_day"
private const val RATE_DAY = "rate_day"
private const val RATED = "rated"

/** Shown over the library screen. [hasProject] gates the review ask until there is work to judge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryNagSheet(hasProject: Boolean, onClaim: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var showing by remember { mutableStateOf<Nag?>(null) }
    // Asked again when the projects arrive, which is after the first frame.
    LaunchedEffect(hasProject) {
        if (showing != null) return@LaunchedEffect
        val today = LocalDate.now().toEpochDay()
        fun day(key: String) = if (prefs.contains(key)) prefs.getLong(key, 0) else null
        val nag = LibraryNag.due(
            giftOffered = PromoClaim.available(context),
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
    ModalBottomSheet(onDismissRequest = { showing = null }) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(if (nag == Nag.GIFT) DesignR.string.promo_popup else DesignR.string.rate_ask),
                style = MaterialTheme.typography.bodyLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
            }
        }
    }
}

private fun openListing(context: Context) {
    val listing = "https://play.google.com/store/apps/details?id=${context.packageName}".toUri()
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, listing).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
