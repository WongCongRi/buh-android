package studio.ai.buh.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.state.GoogleItemKind
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.IconAction
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle

/**
 * The one quiet Google banner (requirement 4.2): only when Google itself needs the user to
 * approve access again — normal token expiry is refreshed silently and never shows anything.
 */
@Composable
fun GoogleReconnectBanner(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val visible = state.google.needsReconnect && !state.googleBannerDismissed
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(Buh.shapes.button).background(c.accentSoft).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Google Calendar & Tasks paused — approve access to resume syncing",
                style = bodyStyle(12.5f, c.accentText, FontWeight.Medium, Leading.SNUG),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(8.dp))
            Chip("Reconnect", ChipTone.Accent, { vm.connectGoogle() }, size = 12.5f, padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
            IconAction(Lucide.X, "Dismiss", { vm.dismissGoogleBanner() }, tint = c.accentText, iconSize = 14.dp)
        }
    }
}

/** GoogleTaskConfirmModal / CalendarConfirmModal (delete): the only confirmation prompt in the app. */
@Composable
fun GoogleDeleteDialog(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val pending = state.pendingGoogleDelete ?: return
    val isTask = pending.kind == GoogleItemKind.Task
    val noRipple = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(c.scrim).clickable(noRipple, null) { vm.cancelGoogleDelete() }.padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 320.dp).fillMaxWidth().shadow(16.dp, Buh.shapes.card).buhCard()
                .clickable(noRipple, null) {}.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Lucide.Trash2, null, Modifier.size(16.dp), tint = c.danger)
                Text(
                    if (isTask) "Delete from Google Tasks?" else "Delete from Google Calendar?",
                    style = bodyStyle(14f, c.text900, FontWeight.SemiBold, Leading.SNUG, family = BuhFonts.display),
                    modifier = Modifier.weight(1f),
                )
                IconAction(Lucide.X, "Cancel", { vm.cancelGoogleDelete() }, tint = c.text400, iconSize = 14.dp, padding = 2.dp)
            }
            Box(Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(pending.title, style = bodyStyle(13f, c.text900, FontWeight.SemiBold, Leading.SNUG))
            }
            Text(
                if (isTask) "This will permanently delete this task from your Google Tasks list."
                else "This will permanently delete this event from your Google Calendar.",
                style = bodyStyle(12.5f, c.text500, leading = Leading.SNUG),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                Chip("Cancel", ChipTone.Subtle, { vm.cancelGoogleDelete() }, size = 13f, padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp))
                Box(
                    Modifier.clip(Buh.shapes.button).background(c.danger).clickable { vm.confirmGoogleDelete() }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        if (isTask) "Delete from Google Tasks" else "Delete from Google Calendar",
                        style = bodyStyle(13f, androidx.compose.ui.graphics.Color.White, FontWeight.Medium, Leading.TIGHT),
                    )
                }
            }
        }
    }
}
