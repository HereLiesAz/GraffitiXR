package com.hereliesaz.graffitixr.common.timelapse

import android.content.Context
import java.util.concurrent.Executors

/** The session the app records with: MP4 into the Movies gallery. */
typealias TimelapseRecorder = TimelapseSession<TimelapseFrame>

// One encoder thread for the process: a recreated Activity does not start another.
private val encoderThread by lazy { Executors.newSingleThreadExecutor { Thread(it, "timelapse-encoder") } }

/** [onResult] is called on the encoder thread. */
fun createTimelapseRecorder(context: Context, onResult: (TimelapseResult) -> Unit): TimelapseRecorder {
    val app = context.applicationContext
    return TimelapseSession(
        executor = encoderThread,
        openSink = { first -> Mp4TimelapseSink(app, first) },
        // The app's external directory is on the same volume as Movies and needs no permission to stat.
        freeBytes = { (app.getExternalFilesDir(null) ?: app.filesDir).usableSpace },
        discard = { it.bitmap.recycle() },
        onResult = onResult,
    )
}
