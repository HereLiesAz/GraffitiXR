package com.hereliesaz.graffitixr.feature.dashboard

import android.content.Context

/** Release builds ship no ONNX Runtime; the bench (src/debug) is never offered in them. */
internal object SuperPointBench {
    @Suppress("UNUSED_PARAMETER")
    fun run(context: Context, onLine: (String) -> Unit) = Unit
}
