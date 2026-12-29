package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.*
import java.io.BufferedOutputStream
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.Deflater

data class AssetRef(
    val entry: String,
    val display: String
)

data class PickedImage(
    val uri: Uri,
    val name: String,
    val dateTaken: Long,
    val dateModified: Long
)

object ProjectEngine {
    private val imageExt = setOf("jpg", "jpeg", "png", "webp")
    fun scan(
        resolver: ContentResolver,
        uri: Uri
    ): Pair<List<AssetRef>, ByteArray> {
        val tmp = File.createTempFile("km_scan", ".kine")

        try {
        resolver.openInputStream(uri)!!.buffered(256 * 1024).use { input ->
            tmp.outputStream().buffered(256 * 1024).use { output ->
                input.copyTo(output, bufferSize = 256 * 1024)
            }
        }

        ZipFile(tmp).use { zip ->
            val metas = zip.entries()
                .asSequence()
                .filter { it.name.endsWith(".kmproject", true) }
                .toList()

            require(metas.size == 1) {
                "لم يتم العثور على ملف مشروع داخلي واحد"
            }

            val bytes = zip.getInputStream(metas[0]).use {
                it.readBytes()
            }

            val refs = Regex(
                "kmm://path-rel/contents%2F([A-Za-z0-9%._() \\-]+)"
            ).findAll(String(bytes, Charsets.ISO_8859_1))
                .mapNotNull { m ->
                    val name = try {
                        "contents/" + URLDecoder.decode(
                            m.groupValues[1],
                            "UTF-8"
                        )
                    } catch (_: Exception) {
                        return@mapNotNull null
                    }

                    if (
                        name.substringAfterLast('.', "").lowercase() in imageExt
                    ) name else null
                }
                .distinct()
                .map {
                    AssetRef(it, it.substringAfterLast('/'))
                }
                .toList()

            require(refs.isNotEmpty()) {
                "لم يتم العثور على صور مرتبطة بالخط الزمني"
            }

            refs.forEach { ref ->
                val imageEntry = zip.getEntry(ref.entry)
                    ?: error("ملف صورة مفقود: ${ref.display}")
                // Read referenced image bytes so ZipFile verifies the entry CRC during import.
                zip.getInputStream(imageEntry).use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (input.read(buffer) != -1) { /* verify complete image entry */ }
                }
            }

            // Match the selectable asset list to actual timeline order, not protobuf byte order.
            val timelineOrder = KineMasterTimingEditor.inspect(bytes)
                .withIndex()
                .associate { it.value.entry to it.index }
            val orderedRefs = refs.sortedBy { timelineOrder[it.entry] ?: Int.MAX_VALUE }
            require(orderedRefs.all { it.entry in timelineOrder }) {
                "تعذر ربط بعض الصور بمواضعها داخل الخط الزمني."
            }
            return orderedRefs to bytes
        }
        } finally {
            tmp.delete()
        }
    }

    fun replace(
        context: Context,
        resolver: ContentResolver,
        source: Uri,
        destination: Uri,
        allTargets: List<AssetRef>,
        replacements: List<PickedImage>,
        removeOldAudio: Boolean,
        narrationUri: Uri? = null,
        narrationDurationMs: Long = 0L,
        semanticCues: List<TimelineCue>? = null,
        onProgress: (Float) -> Unit = {}
    ): Int {
        require(replacements.isNotEmpty() && replacements.size <= allTargets.size)
        // With fewer new images, the remaining template images are removed so the video ends earlier.
        val targets = allTargets.take(replacements.size)
        val droppedEntries = allTargets.drop(replacements.size).map { it.entry }.toSet()

        val temp = File.createTempFile("km_replace", ".kine")
        val exportTemp = File.createTempFile("km_export_verified", ".kine", context.cacheDir)
        val temporaryVideoFiles = mutableListOf<File>()

        return try {
            resolver.openInputStream(source)!!.buffered(256 * 1024).use { input ->
                temp.outputStream().buffered(256 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            }

            val map = targets.mapIndexed { i, ref ->
                ref.entry to replacements[i].uri
            }.toMap()

            var removedAudioLayers = 0
            var retimedAudioForVerification: KineMasterAudioLayerEditor.Result? = null
            ZipFile(temp).use { zip ->
                val projectEntries = zip.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projectEntries.size == 1) {
                    "يجب أن يحتوي القالب على ملف مشروع داخلي واحد فقط."
                }
                val projectEntry = projectEntries.single()

                val templateBytes = zip.getInputStream(projectEntry).use { it.readBytes() }
                val originalProjectBytes = if (droppedEntries.isEmpty()) templateBytes
                    else KineMasterTimingEditor.removeImageLayers(templateBytes, droppedEntries)
                val retimedAudio = if (narrationUri != null) {
                    require(removeOldAudio) {
                        "فعّل حذف صوت القالب القديم قبل إضافة تسجيل الحلقة."
                    }
                    require(targets.isNotEmpty()) { "اختر الصور الجديدة أولاً." }
                    // The archive's asset-reference order is not guaranteed to match timeline order.
                    // Anchor narration to the earliest timeline image among the selected replacement targets.
                    val targetEntries = targets.map { it.entry }.toSet()
                    val originalTimings = KineMasterTimingEditor.inspect(originalProjectBytes)
                    val firstImage = originalTimings
                        .filter { it.entry in targetEntries }
                        .minByOrNull { it.startMs }
                        ?: error("تعذر تحديد بداية أول صورة مستبدلة داخل القالب.")
                    val firstImageIndex = originalTimings.indexOfFirst { it.entry == firstImage.entry }
                    require(firstImageIndex >= 0) { "تعذر تحديد موضع أول صورة في الخط الزمني." }
                    val expectedTargetEntries = originalTimings.drop(firstImageIndex).map { it.entry }.toSet()
                    require(expectedTargetEntries == targetEntries) {
                        "الصور المختارة لا تطابق كل طبقات الصور المتبقية من صورة البداية؛ أعد فحص القالب والصور."
                    }
                    val cueEditedProject = if (semanticCues != null) {
                        require(semanticCues.size == targets.size) {
                            "عدد توقيتات التحليل الدلالي لا يطابق عدد الصور المستبدلة."
                        }
                        TimelineValidator.validate(semanticCues, targets.size, narrationDurationMs)
                        KineMasterTimingEditor.applyCues(
                            originalProjectBytes,
                            semanticCues,
                            firstImage.startMs,
                            firstImageIndex
                        )
                    } else originalProjectBytes
                    val edited = KineMasterAudioLayerEditor.retimeExistingAudio(
                        cueEditedProject, firstImage.startMs, narrationDurationMs
                    )
                    require(zip.getEntry(edited.assetEntry) != null) {
                        "ملف الصوت المرجعي غير موجود داخل القالب: ${edited.assetEntry}"
                    }
                    KineMasterAudioLayerEditor.requireCompatibleAudioFormat(
                        edited.assetEntry,
                        resolver.getType(narrationUri),
                        narrationUri.lastPathSegment
                    )
                    edited
                } else null

                retimedAudioForVerification = retimedAudio
                val cleanedProject = if (removeOldAudio && retimedAudio == null) {
                    KineMasterAudioCleaner.cleanProject(originalProjectBytes)
                } else null

                val projectBytesToWrite = retimedAudio?.projectBytes ?: cleanedProject?.projectBytes
                    ?: originalProjectBytes.takeIf { droppedEntries.isNotEmpty() }
                val narrationAssetEntry = retimedAudio?.assetEntry
                val removedAudioAssets = retimedAudio?.removedAudioAssets.orEmpty()
                removedAudioLayers = retimedAudio?.removedAudioLayers ?: cleanedProject?.removedAudioLayers ?: 0
                val silentVideos = mutableMapOf<String, File>()
                if (removeOldAudio) {
                    zip.entries().asSequence()
                        .filter { it.name.substringAfterLast('.', "").equals("mp4", true) }
                        .forEach { entry ->
                            val sourceVideo = File.createTempFile("km_video_source_", ".mp4", context.cacheDir)
                            val silentVideo = File.createTempFile("km_video_silent_", ".mp4", context.cacheDir)
                            temporaryVideoFiles.add(sourceVideo)
                            temporaryVideoFiles.add(silentVideo)

                            zip.getInputStream(entry).use { input ->
                                sourceVideo.outputStream().use { input.copyTo(it) }
                            }

                            val result = KineMasterAudioCleaner.makeSilentMp4(sourceVideo, silentVideo)
                            if (result != null) {
                                silentVideos[entry.name] = result
                            } else {
                                silentVideo.delete()
                            }
                            sourceVideo.delete()
                        }
                }

                exportTemp.outputStream().buffered(256 * 1024).use { raw ->
                    ZipOutputStream(BufferedOutputStream(raw)).use { out ->
                        // Favor fast export; source media is already compressed (JPEG/MP3/MP4).
                        out.setLevel(Deflater.BEST_SPEED)
                        val entries = zip.entries().asSequence().toList()
                        fun estimatedSize(entry: java.util.zip.ZipEntry): Long {
                            if (removeOldAudio && (
                                    KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, removedAudioAssets) ||
                                        (cleanedProject != null && KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, cleanedProject.removedAudioAssets))
                                    )) return 0L
                            if (narrationAssetEntry != null && entry.name == narrationAssetEntry) {
                                return try {
                                    resolver.openAssetFileDescriptor(narrationUri!!, "r")?.use { it.length }
                                        ?.takeIf { it >= 0L } ?: entry.size.coerceAtLeast(0L)
                                } catch (_: Exception) { entry.size.coerceAtLeast(0L) }
                            }
                            map[entry.name]?.let { uri ->
                                val measured = try {
                                    resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                                } catch (_: Exception) { null }
                                return measured?.takeIf { it >= 0L } ?: entry.size.coerceAtLeast(0L)
                            }
                            if (projectBytesToWrite != null && entry.name == projectEntry.name) {
                                return projectBytesToWrite.size.toLong()
                            }
                            return silentVideos[entry.name]?.length() ?: entry.size.coerceAtLeast(0L)
                        }
                        val totalBytes = entries.sumOf(::estimatedSize).coerceAtLeast(1L)
                        val buffer = ByteArray(128 * 1024)
                        var writtenBytes = 0L
                        fun reportProgress() {
                            onProgress((writtenBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 0.99f))
                        }
                        fun copyTracked(input: java.io.InputStream) {
                            input.use {
                                var count: Int
                                while (it.read(buffer).also { read -> count = read } > 0) {
                                    out.write(buffer, 0, count)
                                    writtenBytes += count
                                    reportProgress()
                                }
                            }
                        }

                        for (entry in entries) {
                            if (removeOldAudio && (
                                    KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, removedAudioAssets) ||
                                        (cleanedProject != null && KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, cleanedProject.removedAudioAssets))
                                    )) continue

                            val replacementUri = map[entry.name]
                                ?: if (narrationAssetEntry != null && entry.name == narrationAssetEntry) narrationUri else null
                            val silentVideo = silentVideos[entry.name]
                            val projectChanged = projectBytesToWrite != null && entry.name == projectEntry.name
                            val unchangedStoredAsset = replacementUri == null && silentVideo == null &&
                                !projectChanged && entry.method == ZipEntry.STORED
                            val newEntry = ZipEntry(entry.name).apply {
                                time = entry.time
                                comment = entry.comment
                                method = if (unchangedStoredAsset) ZipEntry.STORED else ZipEntry.DEFLATED
                                if (method == ZipEntry.STORED) {
                                    size = entry.size
                                    compressedSize = entry.size
                                    crc = entry.crc
                                }
                            }
                            out.putNextEntry(newEntry)

                            when {
                                replacementUri != null -> {
                                    copyTracked(resolver.openInputStream(replacementUri) ?: error("تعذر قراءة الصورة البديلة."))
                                }
                                projectChanged -> {
                                    val changedProjectBytes = projectBytesToWrite
                                        ?: error("بيانات المشروع المعدلة غير موجودة.")
                                    out.write(changedProjectBytes)
                                    writtenBytes += changedProjectBytes.size
                                    reportProgress()
                                }
                                silentVideo != null -> {
                                    copyTracked(silentVideo.inputStream())
                                }
                                else -> {
                                    copyTracked(zip.getInputStream(entry))
                                }
                            }

                            out.closeEntry()
                        }
                        onProgress(0.99f)
                    }
                }

            }

            // Validate the completed archive and every entry before exposing it to the user.
            ZipFile(exportTemp).use { verified ->
                val projectEntries = verified.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projectEntries.size == 1) { "التصدير غير صالح: يجب أن يحتوي ملف KineMaster على مشروع داخلي واحد." }
                verified.entries().asSequence().forEach { entry ->
                    verified.getInputStream(entry).use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (input.read(buffer) >= 0) { /* consume to validate ZIP CRC */ }
                    }
                }
                val inventory = KineMasterTimelineInspector.inspect(
                    verified.getInputStream(projectEntries.single()).use { it.readBytes() }
                )
                if (retimedAudioForVerification != null) {
                    val verifiedAudio = retimedAudioForVerification!!
                    require(inventory.audioLayers == 1) {
                        "فشل التحقق: يجب أن يحتوي المشروع الناتج على مسار الصوت الجديد وحده."
                    }
                    val audio = KineMasterAudioLayerInspector.inspect(
                        verified.getInputStream(projectEntries.single()).use { it.readBytes() }
                    ).single()
                    require(
                        audio.assetEntry == verifiedAudio.assetEntry &&
                            audio.timelineStartMs == verifiedAudio.timelineStartMs &&
                            audio.timelineEndMs == verifiedAudio.timelineEndMs &&
                            audio.sourceDurationMs == verifiedAudio.sourceDurationMs
                    ) { "فشل التحقق من مسار الصوت الجديد." }
                    require(verified.getEntry(verifiedAudio.assetEntry) != null) {
                        "ملف الصوت الجديد غير موجود داخل الحزمة."
                    }
                    if (semanticCues != null) {
                        val verifiedImages = KineMasterTimingEditor.inspect(
                            verified.getInputStream(projectEntries.single()).use { it.readBytes() }
                        )
                        val firstTargetEntry = targets.firstOrNull()?.entry
                            ?: error("لا توجد صورة بداية للتحقق من التوقيتات.")
                        val firstIndex = verifiedImages.indexOfFirst { it.entry == firstTargetEntry }
                        require(firstIndex >= 0) { "اختفت صورة البداية بعد التصدير." }
                        val actualCueImages = verifiedImages.drop(firstIndex)
                        require(actualCueImages.size == semanticCues.size) {
                            "عدد صور الحلقة الناتجة لا يطابق التوقيتات الدلالية."
                        }
                        val anchorMs = actualCueImages.first().startMs
                        semanticCues.forEachIndexed { index, cue ->
                            val actual = actualCueImages[index]
                            require(
                                actual.startMs == anchorMs + cue.startMs &&
                                    actual.endMs == anchorMs + cue.endMs
                            ) { "فشل التحقق من توقيت الصورة ${index + 1} بعد التصدير." }
                        }
                    }
                } else if (removeOldAudio) {
                    require(inventory.audioLayers == 0) {
                        "فشل التحقق: ما زالت هناك مسارات صوت قديمة داخل الخط الزمني."
                    }
                }
            }
            resolver.openOutputStream(destination, "w")!!.use { output ->
                exportTemp.inputStream().buffered(256 * 1024).use { input ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            }
            onProgress(1f)
            removedAudioLayers
        } finally {
            temporaryVideoFiles.forEach { it.delete() }
            exportTemp.delete()
            temp.delete()
        }
    }
}
