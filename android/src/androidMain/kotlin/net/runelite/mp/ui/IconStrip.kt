package net.runelite.mp.ui

import android.graphics.BitmapFactory
import java.awt.event.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.runelite.mp.ui.bridge.PinnedKeys
import net.runelite.mp.ui.bridge.ModifierState
import net.runelite.mp.ui.bridge.KeyDispatch
import net.runelite.mp.ui.bridge.NavBarBridge
import net.runelite.mp.ui.bridge.NavEntry
import net.runelite.mp.ui.bridge.TouchSettings

/** Special key used for the built-in "Plugins" icon (our Compose plugin list).
 *  Not registered through RuneLite's ClientToolbar — we synthesise it locally. */
internal const val NAV_KEY_PLUGINS = "__compose__plugins"

/**
 * Vertical icon column that lists every nav button RuneLite plugins have registered,
 * plus a built-in "Plugins" wrench at the top for our Compose plugin list. The
 * currently-selected key drives what the right-hand content area renders (see
 * [WindowImpl]).
 *
 * Click behaviour:
 *  - Our synthetic "Plugins" icon → flip the selection to it; content area shows the
 *    Compose plugin list.
 *  - Any RL [NavEntry] with a panel opens in the shared Swing host.
 *  - Action-only RL nav (no panel) → fire its onClick. Selection state is unchanged.
 */
@Composable
internal fun NavIconStrip(
    width: androidx.compose.ui.unit.Dp,
    selected: String?,
    onSelect: (String?) -> Unit,
    /** Background opacity when the bar floats over the game; null for the solid bar. */
    overlayAlpha: Float? = null,
)
{
    val pluginsIcon = remember {
        NavBarBridge::class.java.getResourceAsStream("/net/runelite/client/plugins/config/config_icon.png")
            ?.use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
    }
    val entries = remember { mutableStateListOf<NavEntry>() }
    LaunchedEffect(Unit)
    {
        // Re-poll the entry list periodically — plugins that register late (Adventure
        // Guide on QH boot, etc.) appear without a restart this way.
        while (true)
        {
            val next = NavBarBridge.list()
            val same = next.size == entries.size && next.indices.all { entries[it].key == next[it].key }
            if (!same)
            {
                entries.clear()
                entries.addAll(next)
            }
            delay(1500)
        }
    }

    val pins = PinnedKeys.settings.value
    BoxWithConstraints(Modifier.width(width).fillMaxHeight()) {
        val maxKeysHeight = maxHeight * 0.5f
        val barBg = if (overlayAlpha == null) RlPalette.DarkerGray else RlPalette.DarkerGray.copy(alpha = overlayAlpha)
        val barBorder = if (overlayAlpha == null) RlPalette.SurfaceBorder else RlPalette.SurfaceBorder.copy(alpha = overlayAlpha)
        Column(
            modifier = Modifier
                .width(width)
                .fillMaxHeight()
                .background(barBg)
                .border(1.dp, barBorder)
                // Over the game, the bar's empty spots must not pass taps through to it.
                .pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final) }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(4.dp))
            // Our built-in Plugins icon — always at the top. Re-tapping the active icon
            // collapses the panel (state → null) so the user can reclaim the screen
            // without losing context.
            IconButton(
                label = "P",
                tooltip = "Plugins",
                active = selected == NAV_KEY_PLUGINS,
                iconBitmap = pluginsIcon,
            ) {
                if (selected == NAV_KEY_PLUGINS)
                {
                    onSelect(null)
                }
                else
                {
                    onSelect(NAV_KEY_PLUGINS)
                }
            }
            Spacer(Modifier.height(4.dp))
            if (!pins.atBottom) PinnedKeyChips(pins.keys, maxKeysHeight)
            ModifierChip(label = "⌨️", state = net.runelite.mp.ui.bridge.SoftKeyboardController.isKeyboardVisible.value) {
                net.runelite.mp.ui.bridge.SoftKeyboardController.toggle()
            }
            Spacer(Modifier.height(4.dp))
            // Only while a same-version watch has RuneLite open. Engaging it points the
            // Plugins screen at the watch (and tints the chrome blue) until tapped again.
            if (net.runelite.mp.wear.WatchLink.watch != null)
            {
                val link = net.runelite.mp.wear.WatchLink
                ModifierChip(label = "⌚", state = link.configuring) {
                    link.configuring = !link.configuring
                    if (link.configuring && selected != NAV_KEY_PLUGINS)
                    {
                        onSelect(NAV_KEY_PLUGINS)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            // RL-registered nav buttons in the user's order. Long-press an icon and drag it
            // to move it; the order is saved by tooltip. The list scrolls when it overflows.
            ReorderableNavIcons(
                entries = entries,
                order = TouchSettings.settings.value.navOrder,
                selected = selected,
                onSelect = onSelect,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            if (pins.atBottom) PinnedKeyChips(pins.keys, maxKeysHeight)
            // Collapse the bar to a small tab at the screen edge.
            ModifierChip(label = "»", state = false) { TouchSettings.saveNavHidden(true) }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Saved tooltips first, in the saved order; icons the user never moved follow in RuneLite's order. */
private fun applyNavOrder(entries: List<NavEntry>, order: List<String>): List<NavEntry>
{
    if (order.isEmpty()) return entries
    val rank = HashMap<String, Int>()
    order.forEachIndexed { i, tooltip -> rank.putIfAbsent(tooltip, i) }
    return entries.withIndex()
        .sortedWith(compareBy({ rank[it.value.tooltip] ?: (order.size + it.index) }, { it.index }))
        .map { it.value }
}

private val NAV_ICON_SIZE = 32.dp
private val NAV_ICON_GAP = 2.dp

@Composable
private fun ReorderableNavIcons(
    entries: List<NavEntry>,
    order: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier,
)
{
    val ordered = applyNavOrder(entries.toList(), order)
    val currentOrdered by rememberUpdatedState(ordered)
    val currentOrder by rememberUpdatedState(order)
    // While dragging, the live order; null otherwise.
    var dragList by remember { mutableStateOf<List<NavEntry>?>(null) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val lastDragEnd = remember { longArrayOf(0L) }
    val haptic = LocalHapticFeedback.current
    val stepPx = with(LocalDensity.current) { (NAV_ICON_SIZE + NAV_ICON_GAP).toPx() }

    fun finishDrag()
    {
        val list = dragList
        dragList = null
        dragKey = null
        dragOffset = 0f
        lastDragEnd[0] = System.currentTimeMillis()
        if (list != null && list.map { it.key } != currentOrdered.map { it.key })
        {
            // Keep saved positions of icons that are not registered right now.
            val shownTooltips = list.map { it.tooltip }
            TouchSettings.saveNavOrder(shownTooltips + currentOrder.filter { it !in shownTooltips })
        }
    }

    val shown = dragList ?: ordered
    Column(
        modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NAV_ICON_GAP),
    ) {
        shown.forEach { entry ->
            key(entry.key) {
                val isActive = selected == entry.key
                val isDragged = dragKey == entry.key
                IconButton(
                    label = entry.initial,
                    tooltip = entry.tooltip,
                    active = isActive || isDragged,
                    iconBitmap = entry.icon,
                    modifier = Modifier
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragged) dragOffset else 0f
                            val scale = if (isDragged) 1.15f else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        .pointerInput(entry.key) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    dragList = currentOrdered
                                    dragKey = entry.key
                                    dragOffset = 0f
                                },
                                onDragEnd = { finishDrag() },
                                onDragCancel = { finishDrag() },
                            ) { change, amount ->
                                change.consume()
                                val list = dragList?.toMutableList() ?: return@detectDragGesturesAfterLongPress
                                dragOffset += amount.y
                                val i = list.indexOfFirst { it.key == entry.key }
                                if (i < 0) return@detectDragGesturesAfterLongPress
                                if (dragOffset > stepPx / 2 && i < list.lastIndex)
                                {
                                    list.add(i + 1, list.removeAt(i))
                                    dragOffset -= stepPx
                                    dragList = list
                                }
                                else if (dragOffset < -stepPx / 2 && i > 0)
                                {
                                    list.add(i - 1, list.removeAt(i))
                                    dragOffset += stepPx
                                    dragList = list
                                }
                            }
                        },
                ) {
                    // A long press that ends in place must not also count as a tap.
                    if (dragKey != null || System.currentTimeMillis() - lastDragEnd[0] < 400) return@IconButton
                    if (isActive)
                    {
                        // Re-tapping closes the selected panel.
                        onSelect(null)
                    }
                    else if (entry.hasPanel)
                    {
                        // The shared host owns rendering and activation of the original panel.
                        onSelect(entry.key)
                    }
                    else
                    {
                        entry.onClick()
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedKeyChips(keys: List<String>, maxHeight: androidx.compose.ui.unit.Dp) {
    if (keys.isEmpty()) return
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 4.dp),
    ) {
        items(keys, key = { it }) { key ->
            val modifier = ModifierState.Key.entries.firstOrNull { it.label == key }
            ModifierChip(key, modifier != null && ModifierState.isHeld(modifier)) {
                if (modifier != null) ModifierState.toggle(modifier)
                else when (key) {
                    "Space" -> KeyDispatch.sendSpace()
                    "Enter" -> KeyDispatch.sendEnter()
                    "↑" -> KeyDispatch.sendKey(KeyEvent.VK_UP)
                    "↓" -> KeyDispatch.sendKey(KeyEvent.VK_DOWN)
                    "←" -> KeyDispatch.sendKey(KeyEvent.VK_LEFT)
                    "→" -> KeyDispatch.sendKey(KeyEvent.VK_RIGHT)
                    else -> KeyDispatch.sendChar(key.single())
                }
            }
        }
    }
}

/**
 * Toolbar key chip; sticky modifiers use the active state.
 * Amber fill when engaged so the user can see the modifier is "down" at a glance.
 * Uses a 48 dp touch target with a visible boundary even when released.
 */
@Composable
private fun ModifierChip(label: String, state: Boolean, onClick: () -> Unit)
{
    val bg = if (state) RlPalette.AccentSurface else Color.Transparent
    val borderColor = if (state) RlPalette.Accent else RlPalette.SurfaceBorder
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (state) RlPalette.Accent else RlPalette.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun IconButton(
    label: String,
    tooltip: String,
    active: Boolean,
    iconBitmap: androidx.compose.ui.graphics.ImageBitmap?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
)
{
    val bg = if (active) RlPalette.AccentSurface else Color.Transparent
    val border = if (active) RlPalette.Accent else Color.Transparent
    Box(
        modifier
            .size(NAV_ICON_SIZE)
            .clip(RoundedCornerShape(2.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (iconBitmap != null)
        {
            Image(
                bitmap = iconBitmap,
                contentDescription = tooltip,
                contentScale = ContentScale.Fit,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                modifier = Modifier.size(20.dp),
            )
        }
        else
        {
            // Fallback to the first letter of the tooltip when the BufferedImage→Bitmap
            // pass returned null (icon resource missing on the host side, etc.).
            Text(
                label,
                color = if (active) Color.White else RlPalette.TextSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
