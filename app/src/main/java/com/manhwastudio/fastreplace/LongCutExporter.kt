package com.manhwakings.fastreplace

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object LongCutExporter {

    /**
     * The layer drawn above the video: the background with a transparent window, plus the caption.
     * The preview and the export both use it, so what is shown is what gets exported.
     */
    fun overlay(
        background: Bitmap,
        width: Int,
        height: Int,
        placement: Placement,
        title: String,
        part: String,
        captionY: Float
    ): Bitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        // Centre-crop the background to the canvas.
        val scale = maxOf(width.toFloat() / background.width, height.toFloat() / background.height)
        val cropWidth = (width / scale).toInt()
        val cropHeight = (height / scale).toInt()
        val left = (background.width - cropWidth) / 2
        val top = (background.height - cropHeight) / 2
        canvas.drawBitmap(
            background,
            Rect(left, top, left + cropWidth, top + cropHeight),
            Rect(0, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )

        val window = placement.window
        val hole = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        canvas.drawRect(window.left, window.top, window.left + window.width, window.top + window.height, hole)

        val lines = listOf(title.trim(), part.trim()).filter { it.isNotEmpty() }
        if (lines.isNotEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textSize = width * 0.052f
            }
            val widest = lines.maxOf { paint.measureText(it) }
            val maxWidth = width * 0.86f
            if (widest > maxWidth) paint.textSize *= maxWidth / widest
            val lineHeight = paint.textSize * 1.35f
            val boxWidth = lines.maxOf { paint.measureText(it) } + width * 0.08f
            val boxHeight = lineHeight * lines.size + width * 0.02f
            val boxTop = (height * captionY - boxHeight / 2).coerceIn(0f, height - boxHeight)
            val box = RectF((width - boxWidth) / 2, boxTop, (width + boxWidth) / 2, boxTop + boxHeight)
            paint.color = Color.argb(200, 0, 0, 0)
            canvas.drawRoundRect(box, width * 0.025f, width * 0.025f, paint)
            lines.forEachIndexed { index, line ->
                paint.color = if (index == lines.lastIndex && lines.size > 1) Color.rgb(255, 198, 74) else Color.WHITE
                canvas.drawText(line, width / 2f, boxTop + width * 0.01f + lineHeight * index + paint.textSize, paint)
            }
        }
        return result
    }

    /** Exports one segment to [output]. Must be called from the main thread. Cancellable. */
    suspend fun export(
        context: Context,
        source: Uri,
        segment: Segment,
        placement: Placement,
        overlay: Bitmap,
        output: File,
        onProgress: (Float) -> Unit
    ) = coroutineScope {
        val width = overlay.width
        val height = overlay.height
        val item = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(segment.startMs)
                    .setEndPositionMs(segment.endMs)
                    .build()
            )
            .build()

        // Transformation coordinates run from -1 to 1 with y pointing up.
        val video = placement.video
        val moveX = (video.left + video.width / 2) / width * 2 - 1
        val moveY = 1 - (video.top + video.height / 2) / height * 2
        val move = MatrixTransformation {
            Matrix().apply {
                postScale(placement.scale, placement.scale)
                postTranslate(moveX, moveY)
            }
        }
        val effects: List<Effect> = listOf(
            Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT),
            move,
            OverlayEffect(ImmutableList.of<TextureOverlay>(BitmapOverlay.createStaticBitmapOverlay(overlay)))
        )
        val edited = EditedMediaItem.Builder(item).setEffects(Effects(listOf(), effects)).build()

        var transformer: Transformer? = null
        val progress = launch {
            val holder = ProgressHolder()
            while (true) {
                delay(250)
                val current = transformer ?: continue
                if (current.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress / 100f)
                }
            }
        }
        try {
            suspendCancellableCoroutine { continuation ->
                val created = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            continuation.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            continuation.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformer = created
                continuation.invokeOnCancellation { created.cancel() }
                created.start(edited, output.absolutePath)
            }
        } finally {
            progress.cancel()
        }
    }

    /** Publishes a finished file to Movies/ManhwaStudio (app folder before Android 10). */
    suspend fun publish(context: Context, file: File, name: String): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val folder = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "LongCut").apply { mkdirs() }
            file.copyTo(File(folder, name), overwrite = true)
            folder.absolutePath
        } else {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ManhwaStudio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: error("تعذر إنشاء الملف في المعرض.")
            try {
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            "Movies/ManhwaStudio"
        }
    }
}
