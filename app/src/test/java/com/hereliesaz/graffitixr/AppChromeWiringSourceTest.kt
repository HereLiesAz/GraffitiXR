package com.hereliesaz.graffitixr

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wiring that lives inside composables, pinned at source level. */
class AppChromeWiringSourceTest {

    private fun source(name: String) = File("src/main/java/com/hereliesaz/graffitixr/$name.kt").readText()
    private val activity by lazy { source("MainActivity") }
    private val screen by lazy { source("MainScreen") }
    private val chrome by lazy { source("StageChrome") }

    @Test
    fun `no screen bypasses the replacing navigation`() {
        assertFalse(activity.contains("navController.navigate("))
    }

    @Test
    fun `only the stage chrome arms a Doodle capture from the editor screen`() {
        // The one call left is a button's tap; no effect arms on its own.
        assertFalse(screen.contains("selectedBackendHasDoodle"))
    }

    @Test
    fun `opacity scrubs and drags are bracketed as one undo step`() {
        assertTrue(chrome.contains("onStarted = { editorViewModel.onAdjustmentStart() }"))
        assertTrue(chrome.contains("onFinished = { editorViewModel.onAdjustmentEnd() }"))
        assertTrue(screen.contains("if (opacityStarted) editorViewModel.onAdjustmentEnd()"))
        assertTrue(activity.contains("onOpacityStart = { editorViewModel.onAdjustmentStart() }"))
        assertTrue(activity.contains("onOpacityEnd = { editorViewModel.onAdjustmentEnd() }"))
        assertFalse(activity.contains("editorViewModel.onOpacityChanged("))
    }

    @Test
    fun `picture tools are left out without a picture`() {
        for (id in listOf("adjust", "balance", "invert", "blend", "outline", "isolate", "lock")) {
            val item = activity.substringAfter("id = \"design.$id\"").substringBefore("onClick")
            assertTrue("design.$id", item.contains("disabled = noPicture"))
        }
    }

    @Test
    fun `AR overlays stay off the Library and Settings`() {
        assertTrue(activity.contains("val showDiag = inAr && hudVisible &&"))
        assertTrue(activity.contains("if (hudVisible) OffscreenIndicators("))
    }

    @Test
    fun `a shared project file waits while frozen`() {
        // The decision itself is SharedProjectPolicyTest's; this is only that the Activity asks it.
        assertTrue(activity.contains("SharedProjectPolicy.shouldImport(sharedFux != null, shareFrozen)"))
        assertTrue(activity.contains("outState.putParcelable(STATE_PENDING_SHARED_FUX"))
    }

    @Test
    fun `an unreported battery current shows no row`() {
        assertTrue(activity.contains("if (!metrics.batteryMa.isNaN())"))
    }

    @Test
    fun `the update check is not repeated by a recreated Activity`() {
        assertEquals(1, Regex("""UpdateChecker\.check\(""").findAll(activity).count())
        assertTrue(activity.contains("mainViewModel.checkForUpdateOnce { UpdateChecker.check("))
    }

    @Test
    fun `capture controls sit above the measured stage chrome`() {
        assertTrue(chrome.contains("onHeight = onChromeHeight"))
        assertTrue(activity.contains("onChromeHeight = { chromeHeight = it }"))
        assertEquals(3, Regex("bottomClearance = aboveChrome").findAll(activity).count())
        assertFalse(activity.contains("padding(bottom = 160.dp)"))
    }

    @Test
    fun `the mapping message sits above the stage chrome and Place arms the Doodle first`() {
        fun src(p: String) = listOf(java.io.File(p), java.io.File("app/$p")).first { it.exists() }.readText()
        val dir = "src/main/java/com/hereliesaz/graffitixr"
        assertTrue(Regex("""MainScreen\(\s+bottomClearance = chromeHeight,""").containsMatchIn(src("$dir/MainActivity.kt")))
        val chrome = src("$dir/StageChrome.kt")
        assertTrue(chrome.contains("autoDoodleNow -> onDoodleMode()\n"))
        assertTrue(chrome.contains("!doodleAvailable && areaReady -> onAreaMode()"))
    }

    @Test
    fun `what is pinned to the bottom is one stack on the stage chrome`() {
        val activity = listOf("", "app/").map { java.io.File("${it}src/main/java/com/hereliesaz/graffitixr/MainActivity.kt") }
            .first { it.exists() }.readText()
        // The stack sits in the area the chrome leaves free, with its own margin.
        assertTrue(activity.contains("bottom = aboveChrome,"))
        assertTrue(activity.contains("SidewaysLayer(hudArea)"))
        assertTrue(activity.contains("padding(start = 16.dp, end = 16.dp, bottom = 8.dp)"))
        assertFalse(activity.contains("RAIL_SIDE_CONTROLS_BOTTOM"))
        assertFalse(activity.contains("padding(bottom = 140.dp)"))
        assertFalse(activity.contains("bottom = 220.dp"))
    }

    @Test
    fun `transient messages sit above the stage chrome`() {
        val activity = listOf("", "app/").map { java.io.File("${it}src/main/java/com/hereliesaz/graffitixr/MainActivity.kt") }
            .first { it.exists() }.readText()
        assertTrue(activity.contains("HudMessageHost(bottomClearance = chromeHeight, stackClearance = hudBottomHeight)"))
    }

    @Test
    fun `the stage chrome is not drawn over the full-screen Link and glasses screens`() {
        val activity = listOf("", "app/").map { java.io.File("${it}src/main/java/com/hereliesaz/graffitixr/MainActivity.kt") }
            .first { it.exists() }.readText()
        assertTrue(activity.contains("!linkScreenUp && !glassesScreenUp &&"))
    }

    @Test
    fun `the tracking status, camera banner and Link badge go under the top HUD stack, not over it`() {
        val activity = listOf("", "app/").map { java.io.File("${it}src/main/java/com/hereliesaz/graffitixr/MainActivity.kt") }
            .first { it.exists() }.readText()
        assertTrue(activity.contains("padding(top = maxOf(layerBarHeight, underHud))"))
        val stack = activity.substringAfter("if (hudVisible) TimelapseIndicator(timelapse)").substringBefore("// 5. Diagnostic stats panel")
        assertTrue(stack.contains("CameraPermissionDeniedBanner("))
        assertTrue(stack.contains("SyncingBadge("))
        assertFalse(activity.contains(".padding(bottom = 120.dp)"))
    }

    @Test
    fun `the capture screens sit on the stage chrome and leave the middle clear`() {
        val path = "src/main/java/com/hereliesaz/graffitixr/feature/ar/DoodleCreationFlow.kt"
        val flow = listOf("../feature/ar/", "feature/ar/").map { java.io.File(it + path) }.first { it.exists() }.readText()
        assertFalse(flow.contains("bottom = 148.dp"))
        assertFalse(flow.contains("offset(y = (-96).dp)"))
        assertTrue(flow.contains("bottom = bottomClearance + 12.dp"))
    }

    @Test
    fun `gesture, axis and colour-balance read-outs start below the top HUD`() {
        fun src(p: String) = listOf(java.io.File(p), java.io.File("app/$p")).first { it.exists() }.readText()
        val dir = "src/main/java/com/hereliesaz/graffitixr"
        // One read-out, one place: EditorUi's slot above the knobs (RotationReadoutSourceTest).
        assertFalse(src("$dir/MainScreen.kt").contains("RotationAxisFeedback("))
        assertTrue(src("$dir/MainActivity.kt").contains("EditorOverlay(editorViewModel, mainUiState, strings, underHud)"))
    }

    @Test
    fun `the standalone capture and the coach keep off the stage chrome`() {
        fun src(p: String) = listOf("", "app/", "../feature/ar/", "feature/ar/").map { java.io.File(it + p) }
            .first { it.exists() }.readText()
        val overlay = src("src/main/java/com/hereliesaz/graffitixr/feature/ar/SphereSlamStandaloneOverlay.kt")
        assertTrue(overlay.contains("maxOf(32.dp, bottomClearance + 8.dp)"))
        assertTrue(overlay.contains("bottomClearance = bottomClearance,"))
        val activity = src("src/main/java/com/hereliesaz/graffitixr/MainActivity.kt")
        // The coach is centred between the top HUD and the chrome, and above the bottom stack when upright.
        assertTrue(activity.contains("top = hudStackHeight,"))
        assertTrue(activity.contains("bottom = aboveChrome + if (uiTurn == 0) hudBottomHeight else 0.dp,"))
    }
}
