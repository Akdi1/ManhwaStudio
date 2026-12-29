package com.manhwakings.fastreplace

internal fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)

    return "%02d:%02d:%02d".format(
        total / 3600,
        (total % 3600) / 60,
        total % 60
    )
}
