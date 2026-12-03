package studio.ai.buh.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.IconAction
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle

/**
 * The single banner slot (requirement 5.x): one banner at a time, never stacked, by priority —
 * offline (OfflineIndicator.tsx "Offline · Saved locally") first, then the Google reconnect banner.
 */
@Composable
fun BannerSlot(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    if (!state.online) {
        Row(
            Modifier.fillMaxWidth().background(if (c.isDark) Color(0xFF171A18) else studio.ai.buh.ui.theme.Stone.s100.copy(alpha = 0.95f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Lucide.WifiOff, null, Modifier.size(14.dp), tint = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706))
            Spacer(Modifier.size(8.dp))
            Text(
                "Offline · Saved locally", style = bodyStyle(12f, c.text700, FontWeight.Medium, Leading.TIGHT),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    GoogleReconnectBanner(state, vm)
}

/** FoldDeviceFrame activeReminderAlerts: up to 3 reminder cards over the top of the app while it's open. */
@Composable
fun ReminderAlertCards(state: UiState, vm: BuhViewModel, modifier: Modifier = Modifier) {
    val c = Buh.colors
    val pad = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
    AnimatedVisibility(
        state.reminderAlerts.isNotEmpty(), modifier,
        enter = fadeIn() + slideInVertically { -it / 3 }, exit = fadeOut() + slideOutVertically { -it / 3 },
    ) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (alert in state.reminderAlerts.take(3)) {
                Column(
                    Modifier.fillMaxWidth().shadow(10.dp, Buh.shapes.card).clip(Buh.shapes.card)
                        .background(if (c.isDark) Color(0xFF1A1E1C) else Color.White).border(1.dp, c.accentBorder, Buh.shapes.card)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 2.dp).size(32.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                            Icon(Lucide.Bell, null, Modifier.size(16.dp), tint = c.accentText)
                        }
                        Spacer(Modifier.size(10.dp))
                        Column(Modifier.weight(1f).plainClickable { vm.openReminderAlert(alert) }) {
                            Text(alert.title, style = bodyStyle(14f, c.text900, FontWeight.SemiBold, Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (alert.label.isNotBlank()) {
                                Text(
                                    alert.label, style = bodyStyle(12f, c.text500, leading = Leading.TIGHT, tabular = true),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        IconAction(Lucide.X, "Dismiss reminder alert", { vm.dismissReminderAlert(alert.id) }, tint = c.text400, iconSize = 14.dp, padding = 4.dp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                        Chip("Snooze 10m", ChipTone.Subtle, { vm.reminderAlertAction(alert, done = false) }, size = 12f, padding = pad)
                        Chip("Done", ChipTone.Accent, { vm.reminderAlertAction(alert, done = true) }, size = 12f, padding = pad)
                    }
                }
            }
        }
    }
}
