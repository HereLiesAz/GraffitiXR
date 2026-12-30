package com.hereliesaz.graffitixr.common.timelapse

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import timber.log.Timber
import java.io.File
import java.io.IOException

/** A captured picture. [bottomUp] marks a GL readback, whose first row is the bottom one. */
class TimelapseFrame(val bitmap: Bitmap, val bottomUp: Boolean = false)

private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
private const val CODEC_TIMEOUT_US = 100_000L
private const val CODEC_ATTEMPTS = 50

/** The hardware H.264 encoder this device offers for byte-buffer input, if it has one. */
object TimelapseEncoders {
    private val info: MediaCodecInfo? by lazy { find() }

    /** False where a time-lapse cannot be recorded: the control is then not offered. */
    val isAvailable: Boolean get() = info != null

    internal fun hardware(): MediaCodecInfo = info ?: throw IOException("No hardware H.264 encoder")

    private fun find(): MediaCodecInfo? = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { codec ->
            codec.isEncoder &&
                codec.supportedTypes.any { it.equals(MIME, ignoreCase = true) } &&
                isHardware(codec) &&
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible in
                codec.getCapabilitiesForType(MIME).colorFormats
        }
    } catch (e: RuntimeException) {
        Timber.w(e, "Time-lapse: cannot list codecs")
        null
    }

    private fun isHardware(codec: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            codec.isHardwareAccelerated
        } else {
            !codec.name.startsWith("OMX.google.") && !codec.name.startsWith("c2.android.")
        }
}

/**
 * Encodes frames into an MP4 under Movies/GraffitiXR. The video size is fixed by the first frame.
 * On API 26-28 the caller must already hold `WRITE_EXTERNAL_STORAGE`, as for picture export.
 * All calls come from one thread.
 */
class Mp4TimelapseSink(private val context: Context, first: TimelapseFrame) : TimelapseSink<TimelapseFrame> {
    private val size: TimelapseSize
    private val codec: MediaCodec
    private var uri: Uri? = null
    private var file: ParcelFileDescriptor? = null
    private var muxer: MediaMuxer? = null
    private var track = -1
    private var muxed = 0
    private var queued = 0
    private val info = MediaCodec.BufferInfo()
    private val picture: Bitmap
    private val canvas: Canvas
    private val pixels: IntArray
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        val encoder = TimelapseEncoders.hardware()
        val video = encoder.getCapabilitiesForType(MIME).videoCapabilities
            ?: throw IOException("Encoder reports no video capabilities")
        size = TimelapseMath.choose(
            first.bitmap.width, first.bitmap.height, video.widthAlignment, video.heightAlignment,
        ) { video.isSizeSupported(it.width, it.height) }
            ?: throw IOException("Encoder supports no size for ${first.bitmap.width}x${first.bitmap.height}")
        picture = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        canvas = Canvas(picture)
        pixels = IntArray(size.width * size.height)
        val format = MediaFormat.createVideoFormat(MIME, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, TimelapseMath.bitRate(size))
            setInteger(MediaFormat.KEY_FRAME_RATE, TIMELAPSE_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        }
        codec = MediaCodec.createByCodecName(encoder.name)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            openOutput()
        } catch (e: Exception) {
            release()
            deleteOutput()
            throw e
        }
    }

    private fun openOutput() {
        val name = "GraffitiXR_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/GraffitiXR")
                // Hidden from the gallery until the file is finalised.
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else {
                // Without a path, older releases file the video outside Movies.
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "GraffitiXR")
                dir.mkdirs()
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, File(dir, name).absolutePath)
            }
        }
        val resolver = context.contentResolver
        val row = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore returned no row")
        uri = row
        val fd = resolver.openFileDescriptor(row, "rw") ?: throw IOException("Cannot open $row")
        file = fd
        muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    private var marker: TimelapseMarker? = null

    override fun mark(marker: TimelapseMarker) {
        this.marker = marker
    }

    override fun write(frame: TimelapseFrame) {
        draw(frame)
        val mark = marker ?: return encode()
        marker = null
        badge(mark)
        picture.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
        repeat(TIMELAPSE_MARK_HOLD) { encode() }
    }

    /** White on black, bottom left: the swatch, then the coat's number. */
    private fun badge(mark: TimelapseMarker) {
        val side = minOf(size.width, size.height) * 0.07f
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = side * 0.8f
            isFakeBoldText = true
        }
        val bottom = size.height - side
        val box = RectF(side, bottom - side * 1.5f, side * 2.75f + text.measureText(mark.label), bottom)
        canvas.drawRect(box, Paint().apply { color = Color.BLACK })
        val swatch = RectF(box.left + side * 0.25f, box.top + side * 0.25f, box.left + side * 1.25f, box.bottom - side * 0.25f)
        canvas.drawRect(swatch, Paint().apply { color = mark.argb.toInt() })
        canvas.drawRect(swatch, Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f })
        canvas.drawText(mark.label, swatch.right + side * 0.25f, box.bottom - side * 0.45f, text)
    }

    private fun encode() {
        val index = inputBuffer()
        // The capacity is read first: asking for the image invalidates the buffer.
        val capacity = codec.getInputBuffer(index)?.capacity() ?: throw IOException("No input buffer")
        val image = codec.getInputImage(index) ?: throw IOException("No input image")
        val (y, u, v) = image.planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
        Yuv420.fromArgb(pixels, size.width, size.height, y, u, v)
        codec.queueInputBuffer(index, 0, capacity, TimelapseMath.presentationTimeUs(queued), 0)
        queued++
        drain(endOfStream = false)
    }

    /** The frame into [pixels] at the video size, upright and letterboxed. */
    private fun draw(frame: TimelapseFrame) {
        val src = frame.bitmap
        val to = TimelapseMath.letterbox(src.width, src.height, size.width, size.height)
        val matrix = Matrix()
        matrix.setRectToRect(
            RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()),
            RectF(to.left, to.top, to.right, to.bottom),
            Matrix.ScaleToFit.FILL,
        )
        if (frame.bottomUp) matrix.preScale(1f, -1f, src.width / 2f, src.height / 2f)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(src, matrix, paint)
        picture.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
    }

    private fun inputBuffer(): Int {
        repeat(CODEC_ATTEMPTS) {
            val index = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (index >= 0) return index
            drain(endOfStream = false)
        }
        throw IOException("Encoder stopped accepting frames")
    }

    private fun drain(endOfStream: Boolean) {
        val out = muxer ?: return
        var idle = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) CODEC_TIMEOUT_US else 0L)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = out.addTrack(codec.outputFormat)
                    out.start()
                }
                index >= 0 -> {
                    val data = codec.getOutputBuffer(index)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (data != null && !config && info.size > 0 && track >= 0) {
                        data.position(info.offset)
                        data.limit(info.offset + info.size)
                        out.writeSampleData(track, data, info)
                        muxed++
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                // Nothing ready: between frames that is normal, at the end wait a bounded time.
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idle >= CODEC_ATTEMPTS) return
                }
            }
        }
    }

    override fun close(): Boolean {
        try {
            val index = inputBuffer()
            codec.queueInputBuffer(
                index, 0, 0, TimelapseMath.presentationTimeUs(queued), MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            drain(endOfStream = true)
        } catch (e: Exception) {
            // What already reached the muxer is still a playable video once it is stopped.
            Timber.w(e, "Time-lapse: encoder did not flush")
        }
        var kept = muxed > 0
        if (kept) {
            try {
                muxer?.stop()
            } catch (e: Exception) {
                Timber.e(e, "Time-lapse: muxer could not finish the file")
                kept = false
            }
        }
        release()
        if (kept) publish() else deleteOutput()
        return kept
    }

    private fun publish() {
        val row = uri ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        context.contentResolver.update(row, values, null, null)
    }

    private fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { muxer?.release() }
        muxer = null
        runCatching { file?.close() }
        file = null
    }

    private fun deleteOutput() {
        uri?.let { row -> runCatching { context.contentResolver.delete(row, null, null) } }
        uri = null
    }
}
