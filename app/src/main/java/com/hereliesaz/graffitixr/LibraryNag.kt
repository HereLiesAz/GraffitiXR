package com.hereliesaz.graffitixr

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.minimumInteractiveComponentSize
import com.hereliesaz.graffitixr.design.help.HelpCard
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.help.LocalHelp
import com.hereliesaz.graffitixr.design.help.helped
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.net.toUri
import com.google.android.play.core.review.ReviewManagerFactory
import com.hereliesaz.graffitixr.design.components.LocalPhoneTurn
import com.hereliesaz.graffitixr.design.components.LocalUiTurn
import com.hereliesaz.graffitixr.design.components.TurnedWhole
import com.hereliesaz.graffitixr.design.R as DesignR
import kotlin.math.cos
import kotlin.math.sin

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
    ModalBottomSheet(
        onDismissRequest = { showing = emptySet(); onDismiss() },
        containerColor = SheetStyle.Surface,
    ) {
        // A window of its own: it turns by how the phone is held.
        CompositionLocalProvider(LocalUiTurn provides LocalPhoneTurn.current) {
            TurnedWhole {
                Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    // No "?" here, but help left on elsewhere still answers a tap: this is where it says it.
                    HelpCard(LocalHelp.current)
                    if (step == Step.FOLLOW_UP) {
                        AppHeader(DesignR.string.did_rate, other = false)
                        if (Nag.GIFT in showing) {
                            HorizontalDivider(color = SheetStyle.Divider)
                            AppHeader(DesignR.string.gift_also, other = true)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StarButton(DesignR.string.go_back, HelpTopic.CLOSE) {
                                showing = showing + Nag.RATE
                                step = Step.OFFER
                            }
                            if (Nag.GIFT in showing) {
                                Link(DesignR.string.promo_popup_claim, HelpTopic.WEB_LINK) {
                                    showing = showing - Nag.GIFT
                                    onClaim()
                                    onDismiss()
                                }
                            }
                        }
                        return@Column
                    }
                    AppHeader(
                        when {
                            showing.size > 1 -> DesignR.string.nag_both
                            Nag.GIFT in showing -> DesignR.string.promo_popup
                            else -> DesignR.string.rate_ask
                        },
                        other = false,
                    )
                    // Each action takes only itself away, so the other is still there to take.
                    Actions {
                        Link(DesignR.string.promo_popup_later, HelpTopic.CLOSE) { showing = emptySet(); onDismiss() }
                        if (Nag.RATE in showing) {
                            Pill(DesignR.string.rate_yes, HelpTopic.WEB_LINK, outlined = true) {
                                showing = showing - Nag.RATE
                                step = Step.AWAY
                                // Asked once; the follow-up's star is the way back for anyone who didn't.
                                prefs.edit { putBoolean(RATED, true) }
                                askForReview(activity, context) {
                                    // No follow-up for someone who already has the other app.
                                    if (PromoClaim.hasOther(context)) onDismiss() else step = Step.FOLLOW_UP
                                }
                            }
                        }
                        if (Nag.GIFT in showing) {
                            Pill(DesignR.string.promo_popup_claim, HelpTopic.WEB_LINK, fill = SheetStyle.Blue, color = SheetStyle.OnBlue) {
                                showing = showing - Nag.GIFT
                                onClaim()
                                if (showing.isEmpty()) onDismiss()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The sheet is dressed like Play's own rating card, not like the app: its greys, its blue, the system font. */
private object SheetStyle {
    val Surface = Color(0xFF1F1F1F)
    val Text = Color(0xFFE3E3E3)
    val Body = Color(0xFFC4C7C5)
    val Blue = Color(0xFFA8C7FA)
    val OnBlue = Color(0xFF062E6F)
    val Outline = Color(0xFF8E918F)
    val Divider = Color(0xFF444746)
    val Sunset = Color(0xFFFFA033)
    val OnSunset = Color(0xFF3A1600)
}

/** Twelve points: Material 3 Expressive's "burst". */
private val Burst = GenericShape { size, _ ->
    val points = 24
    for (i in 0 until points) {
        val reach = if (i % 2 == 0) 0.5f else 0.375f
        val angle = 2 * Math.PI * i / points - Math.PI / 2
        val x = size.width * (0.5f + reach * cos(angle).toFloat())
        val y = size.height * (0.5f + reach * sin(angle).toFloat())
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

@Composable
private fun AppHeader(line: Int, other: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(
            painterResource(if (other) R.drawable.stencil_artist_icon else R.drawable.graffitixr_icon),
            contentDescription = null,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (other) "Stencil Artist" else "GraffitiXR",
                color = SheetStyle.Text, fontFamily = FontFamily.Default, fontSize = 16.sp, fontWeight = FontWeight.Medium,
            )
            Text(stringResource(line), color = SheetStyle.Body, fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) { content() }
}

@Composable
private fun Label(text: Int, color: Color) =
    Text(stringResource(text), color = color, fontFamily = FontFamily.Default, fontSize = 14.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Link(text: Int, help: HelpTopic, onClick: () -> Unit) = Pill(text, help, onClick = onClick)

@Composable
private fun Pill(
    text: Int,
    help: HelpTopic,
    fill: Color = Color.Transparent,
    color: Color = SheetStyle.Blue,
    outlined: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape).background(fill)
            .then(if (outlined) Modifier.border(1.dp, SheetStyle.Outline, CircleShape) else Modifier)
            .helped(help).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) { Label(text, color) }
}

@Composable
private fun StarButton(text: Int, help: HelpTopic, onClick: () -> Unit) {
    Box(
        Modifier.size(144.dp).clip(Burst).helped(help).clickable(role = Role.Button, onClick = onClick).background(SheetStyle.Sunset),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(text),
            modifier = Modifier.padding(horizontal = 24.dp),
            color = SheetStyle.OnSunset, fontFamily = FontFamily.Default, fontSize = 14.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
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
