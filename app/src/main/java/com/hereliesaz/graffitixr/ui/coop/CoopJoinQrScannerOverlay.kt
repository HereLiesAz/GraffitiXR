package com.hereliesaz.graffitixr.ui.coop

import androidx.activity.compose.rememberLauncherForActivityResult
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
    LaunchedEffect(Unit) {
        val opts = ScanOptions().apply {
            setPrompt(prompt)
            setBeepEnabled(false)
            setOrientationLocked(false)
        }
        launcher.launch(opts)
    }
}
