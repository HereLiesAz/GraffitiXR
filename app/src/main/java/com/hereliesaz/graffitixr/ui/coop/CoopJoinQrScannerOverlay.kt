package com.hereliesaz.graffitixr.ui.coop

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun CoopJoinQrScannerOverlay(
    onScanned: (String) -> Unit,
    onCancelled: () -> Unit,
) {
    val launcher = rememberLauncherForActivityResult(ScanContract()) { result ->
        if (result.contents == null) onCancelled()
        else onScanned(result.contents)
    }
    // The scanner is its own screen, so its instruction is the only tutorial it can carry.
    val prompt = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coach_scan)
    // Once per request: a recreated activity gets the running scanner's result, not a second scanner.
    var launched by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (launched) return@LaunchedEffect
        launched = true
        val opts = ScanOptions().apply {
            setPrompt(prompt)
            setBeepEnabled(false)
            setOrientationLocked(false)
        }
        launcher.launch(opts)
    }
}
