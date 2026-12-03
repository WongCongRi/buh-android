package studio.ai.buh.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import studio.ai.buh.ui.theme.Buh

/**
 * GlobalSearchModal: the result opened from search is scrolled into view and tinted with the soft accent
 * while [active] (the view model clears it after 4.5s), fading in and out over 300ms.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.searchHighlight(active: Boolean): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        if (active) {
            delay(150) // let the screen switch and lay out first
            runCatching { requester.bringIntoView() }
        }
    }
    val bg by animateColorAsState(if (active) Buh.colors.accentSoft else Color.Transparent, tween(300), label = "searchHighlight")
    this.bringIntoViewRequester(requester).background(bg)
}
