package com.manhwakings.fastreplace

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = Color(0xFF9B5CFF),
                        secondary = Color(0xFF38BDF8),
                        background = Color(0xFF090B18),
                        surface = Color(0xFF171A2E)
                    )
                ) {
                    var longCut by remember { mutableStateOf(false) }
                    if (longCut) {
                        BackHandler { longCut = false }
                        LongCutScreen { longCut = false }
                    } else {
                        EpisodeScreen(onOpenLongCut = { longCut = true })
                    }
                }
            }
        }
    }
}
