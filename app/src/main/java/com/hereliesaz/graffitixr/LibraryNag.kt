package com.hereliesaz.graffitixr

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.android.play.core.review.ReviewManagerFactory
import com.hereliesaz.graffitixr.design.convey.LocalControlHeight
import androidx.core.content.edit
import androidx.core.net.toUri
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
import com.hereliesaz.graffitixr.design.convey.GxrConveyTheme

/**
 * The library screen's bottom sheet: a free app and/or a review ask, side by side. Neither depends on the
 * other, and the wording must never say it does: Play forbids giving anything for a rating.
 */
enum class Nag { GIFT, RATE }

object LibraryNag {
    /** What the sheet holds, each time the library is opened. */
    internal fun due(giftOffered: Boolean, rateOffered: Boolean, rated: Boolean): Set<Nag> = buildSet {
        if (giftOffered) add(Nag.GIFT)
        if (rateOffered && !rated) add(Nag.RATE)
    }
}

private const val PREFS = "library_nag"
private const val RATED = "rated"
private const val NONE_LEFT = "none_left"
private val SheetButtonHeight = 36.dp

/** Where the sheet is: offering, out of the way for Play's rating card, or asking how that went. */
private enum class Step { OFFER, AWAY, FOLLOW_UP }

/** The server's answer to a claim: while it is out of codes, the Stencil tool goes to the listing instead. */
internal fun noteCodesLeft(context: Context, left: Boolean) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(NONE_LEFT, !left) }

/** Whether the Stencil tool shows the offer: eligible, and the last claim did not find the codes gone. */
internal fun giftOpen(context: Context): Boolean = PromoClaim.available(context) &&
    !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(NONE_LEFT, false)

/** Shown over the library screen, and by the Stencil tool. [hasProject] gates the review ask until there is work to judge. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryNagSheet(hasProject: Boolean, dismissed: Boolean, onDismiss: () -> Unit, onClaim: () -> Unit) {
    // The review card is shown over the activity, which the sheet's own window is not.
    val activity = LocalContext.current.findActivity()
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var showing by remember { mutableStateOf(emptySet<Nag>()) }
    var step by remember { mutableStateOf(Step.OFFER) }
    var asked by remember { mutableStateOf(false) }
    // Asked again when the projects arrive, which is after the first frame.
    LaunchedEffect(hasProject) {
        if (dismissed) return@LaunchedEffect
        showing = LibraryNag.due(
            // Offered even after a claim found none left: more codes get added.
            giftOffered = PromoClaim.available(context),
            rateOffered = hasProject && StencilArtistLink.installerOf(context) == StencilArtistLink.PLAY_INSTALLER,
            rated = prefs.getBoolean(RATED, false),
        )
    }
    if (dismissed || step == Step.AWAY || (step == Step.OFFER && showing.isEmpty())) return
    val help = LocalHelp.current
    ModalBottomSheet(onDismissRequest = { showing = emptySet(); onDismiss() }) {
        GxrConveyTheme {
            // A window of its own: it turns by how the phone is held.
            CompositionLocalProvider(LocalUiTurn provides LocalPhoneTurn.current) {
                TurnedWhole {
                    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (step == Step.FOLLOW_UP) {
                            HelpCard(help)
                            if (asked) {
                                Text(stringResource(DesignR.string.did_rate), style = MaterialTheme.typography.bodyLarge)
                                SheetRow {
                                    // Only a yes stops the ask: Play reports nothing, so this is all there is to go on.
                                    GxrButton(
                                        text = stringResource(DesignR.string.answer_yes),
                                        help = HelpTopic.CLOSE,
                                        onClick = {
                                            prefs.edit { putBoolean(RATED, true) }
                                            asked = false
                                            if (Nag.GIFT !in showing) onDismiss()
                                        },
                                    )
                                    GxrButton(
                                        text = stringResource(DesignR.string.answer_no),
                                        help = HelpTopic.CLOSE,
                                        onClick = {
                                            asked = false
                                            if (Nag.GIFT !in showing) onDismiss()
                                        },
                                    )
                                }
                            }
                            // Offered whatever the answer above, or with none.
                            if (Nag.GIFT in showing) {
                                Text(stringResource(DesignR.string.gift_also), style = MaterialTheme.typography.bodyLarge)
                                SheetRow {
                                    GxrButton(
                                        text = stringResource(DesignR.string.go_back),
                                        help = HelpTopic.CLOSE,
                                        onClick = {
                                            if (!prefs.getBoolean(RATED, false)) showing = showing + Nag.RATE
                                            step = Step.OFFER
                                        },
                                    )
                                    GxrButton(
                                        text = stringResource(DesignR.string.promo_popup_claim),
                                        help = HelpTopic.WEB_LINK,
                                        kind = GxrButtonKind.Primary,
                                        onClick = {
                                            showing = showing - Nag.GIFT
                                            onClaim()
                                            if (!asked) onDismiss()
                                        },
                                    )
                                }
                            }
                            HelpToggle(help)
                            return@Column
                        }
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
                            CompositionLocalProvider(LocalControlHeight provides SheetButtonHeight) {
                                if (Nag.RATE in showing) {
                                    GxrButton(
                                        text = stringResource(DesignR.string.rate_yes),
                                        help = HelpTopic.WEB_LINK,
                                        kind = GxrButtonKind.Primary,
                                        onClick = {
                                            showing = showing - Nag.RATE
                                            step = Step.AWAY
                                            askForReview(activity, context) {
                                                asked = true
                                                step = Step.FOLLOW_UP
                                            }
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
                                            if (showing.isEmpty()) onDismiss()
                                        },
                                    )
                                }
                                GxrButton(
                                    text = stringResource(DesignR.string.promo_popup_later),
                                    help = HelpTopic.CLOSE,
                                    onClick = { showing = emptySet(); onDismiss() },
                                )
                            }
                            HelpToggle(help)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SheetRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CompositionLocalProvider(LocalControlHeight provides SheetButtonHeight) { content() }
    }
}

/**
 * Asks Play for its own rating card, then calls [done]: when the card closes, or at once if it never showed. Play decides whether to show it and reports neither that nor what the
 * user did with it. The listing opens only when the card cannot be requested at all.
 */
private fun askForReview(activity: Activity?, context: Context, done: () -> Unit) {
    if (activity == null) {
        openListing(context)
        return done()
    }
    val reviews = ReviewManagerFactory.create(activity)
    reviews.requestReviewFlow().addOnCompleteListener { request ->
        if (request.isSuccessful) {
            reviews.launchReviewFlow(activity, request.result).addOnCompleteListener { flow ->
                if (!flow.isSuccessful) openListing(context)
                done()
            }
        } else {
            openListing(context)
            done()
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openListing(context: Context) {
    val listing = "https://play.google.com/store/apps/details?id=${context.packageName}".toUri()
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, listing).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
