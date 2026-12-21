package dev.verdant.feature.gamepad

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A controller button drawn the way it looks on [family]'s controller: coloured face buttons, named shoulders. */
@Composable
fun PadGlyph(button: PadButton, family: PadFamily, modifier: Modifier = Modifier, size: Dp = 26.dp) {
    val label = PadLabels.label(button, family)
    val color = PadLabels.color(button, family)?.let { Color(it) }
    val face = button in listOf(PadButton.A, PadButton.B, PadButton.X, PadButton.Y)
    val shape = if (face || label.length == 1) CircleShape else RoundedCornerShape(size / 3)
    val fill = if (family == PadFamily.PLAYSTATION && face) Color(0xFF1E1E24) else color ?: Color(0xFF2C2C34)
    val text = if (family == PadFamily.PLAYSTATION && face) color ?: Color.White else Color.White
    Box(
        modifier.height(size).defaultMinSize(minWidth = size).background(fill, shape).border(1.dp, Color.White.copy(alpha = 0.35f), shape)
            .padding(horizontal = if (label.length > 1) 6.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = text, fontWeight = FontWeight.Bold, fontSize = (size.value * if (label.length > 2) 0.38f else 0.5f).sp, maxLines = 1)
    }
}

/** The name of a command, as shown in prompts and the remapping list. */
@Composable
fun commandName(c: PadCommand): String = stringResource(
    when (c) {
        PadCommand.NONE -> R.string.pc_none
        PadCommand.JUMP -> R.string.pc_jump
        PadCommand.SNEAK -> R.string.pc_sneak
        PadCommand.SPRINT -> R.string.pc_sprint
        PadCommand.ATTACK -> R.string.pc_attack
        PadCommand.USE -> R.string.pc_use
        PadCommand.PICK_BLOCK -> R.string.pc_pick
        PadCommand.INVENTORY -> R.string.pc_inventory
        PadCommand.DROP -> R.string.pc_drop
        PadCommand.SWAP_HANDS -> R.string.pc_swap
        PadCommand.HOTBAR_PREV -> R.string.pc_hotbar_prev
        PadCommand.HOTBAR_NEXT -> R.string.pc_hotbar_next
        PadCommand.CHAT -> R.string.pc_chat
        PadCommand.COMMAND -> R.string.pc_command
        PadCommand.PLAYER_LIST -> R.string.pc_players
        PadCommand.ADVANCEMENTS -> R.string.pc_advancements
        PadCommand.PERSPECTIVE -> R.string.pc_perspective
        PadCommand.HIDE_HUD -> R.string.pc_hide_hud
        PadCommand.SCREENSHOT -> R.string.pc_screenshot
        PadCommand.DEBUG -> R.string.pc_debug
        PadCommand.PAUSE -> R.string.pc_pause
        PadCommand.MENU_CLICK -> R.string.pc_click
        PadCommand.MENU_RIGHT_CLICK -> R.string.pc_right_click
        PadCommand.MENU_BACK -> R.string.pc_back
        PadCommand.MENU_SHIFT -> R.string.pc_shift
        PadCommand.MENU_TAB -> R.string.pc_tab
        PadCommand.MENU_UP -> R.string.pc_up
        PadCommand.MENU_DOWN -> R.string.pc_down
        PadCommand.MENU_LEFT -> R.string.pc_left
        PadCommand.MENU_RIGHT -> R.string.pc_right
        PadCommand.SCROLL_UP -> R.string.pc_scroll_up
        PadCommand.SCROLL_DOWN -> R.string.pc_scroll_down
    },
)

/** Commands the in-game prompt strip shows, in order, when they are mapped. */
private val GAME_PROMPTS = listOf(PadCommand.JUMP, PadCommand.ATTACK, PadCommand.USE, PadCommand.INVENTORY, PadCommand.SNEAK, PadCommand.PAUSE)
private val MENU_PROMPTS = listOf(PadCommand.MENU_CLICK, PadCommand.MENU_BACK, PadCommand.MENU_RIGHT_CLICK, PadCommand.SCROLL_UP)

/** The button prompts shown in game: glyph and action for the main commands of [profile]. */
@Composable
fun PadPrompts(profile: PadProfile, family: PadFamily, inGame: Boolean, modifier: Modifier = Modifier) {
    val items = (if (inGame) GAME_PROMPTS else MENU_PROMPTS).mapNotNull { c -> profile.buttonFor(c, inGame)?.let { it to c } }
    if (items.isEmpty()) return
    Row(
        modifier.background(Color(0xB0101014), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (b, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                PadGlyph(b, family, size = 22.dp)
                Text(commandName(c), color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 5.dp))
            }
        }
    }
}

/** "Xbox controller", "PlayStation controller"… */
@Composable
fun familyName(f: PadFamily): String = stringResource(
    when (f) {
        PadFamily.XBOX -> R.string.pf_xbox
        PadFamily.PLAYSTATION -> R.string.pf_playstation
        PadFamily.SWITCH -> R.string.pf_switch
        PadFamily.GENERIC -> R.string.pf_generic
    },
)
