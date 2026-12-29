package com.manhwakings.fastreplace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * One sentence at a time: listen to it, then tap the last image that belongs to it.
 * counts.size is the sentence being worked on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SentenceSync(
    images: List<PickedImage>,
    starts: List<Long>,
    counts: List<Int>,
    durationMs: Long,
    playing: Boolean,
    enabled: Boolean,
    onPlay: (Long, Long) -> Unit,
    onPause: () -> Unit,
    onSplit: () -> Unit,
    onMergeNext: () -> Unit,
    onAssign: (Int) -> Unit,
    onUndo: () -> Unit,
    onRestart: () -> Unit
) {
    val index = counts.size
    val assigned = counts.sum()
    val finished = assigned == images.size

    Text("وُزعت $assigned من ${images.size} صورة")
    LinearProgressIndicator(progress = { assigned.toFloat() / images.size }, modifier = Modifier.fillMaxWidth())

    if (!finished && index < starts.size) {
        val from = starts[index]
        val to = starts.getOrNull(index + 1) ?: durationMs
        val last = index == starts.lastIndex
        Text("الجملة ${index + 1} من ${starts.size}: ${formatTime(from)} ← ${formatTime(to)}")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { if (playing) onPause() else onPlay(from, to) }, enabled = enabled) {
                Text(if (playing) "إيقاف" else "استمع للجملة")
            }
            OutlinedButton(onClick = onSplit, enabled = enabled && playing) { Text("قسّم هنا") }
            OutlinedButton(onClick = onMergeNext, enabled = enabled && !last) { Text("ادمج مع التالية") }
        }
        Text(
            if (last) "هذه آخر جملة: اضغط آخر صورة لتأخذ كل الصور المتبقية."
            else "اضغط آخر صورة تخص هذه الجملة (كل ما قبلها من المتبقي يدخل معها)."
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(images.size - assigned) { offset ->
                val number = assigned + offset
                val selectable = enabled && (!last || number == images.lastIndex)
                Column(
                    Modifier.clickable(enabled = selectable) { onAssign(offset + 1) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AsyncImage(
                        images[number].uri, null, Modifier.width(110.dp).height(180.dp),
                        contentScale = ContentScale.Fit
                    )
                    Text("${number + 1}")
                }
            }
        }
        if (index > 0 && !last) {
            TextButton(onClick = { onAssign(0) }, enabled = enabled) { Text("لا صورة جديدة: تبقى السابقة") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = onUndo, enabled = enabled && counts.isNotEmpty()) { Text("تراجع عن جملة") }
        TextButton(onClick = onRestart, enabled = enabled) { Text("إعادة التقسيم") }
    }
}
