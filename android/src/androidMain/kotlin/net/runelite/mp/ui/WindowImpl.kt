package net.runelite.mp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import net.runelite.mp.MainActivity
import net.runelite.mp.ui.bridge.PluginRow

/**
 * Three-zone chrome. The icon strip is pinned to the FAR right so the chosen panel's
 * content lives immediately to its left (closest to the game viewport) — the same
 * mental model as RuneLite desktop's east sidebar.
 *
 *   ┌─────────────────────────────┬───────────┬──┐
 *   │                             │           │I │
 *   │       game viewport         │  content  │c │
 *   │                             │   panel   │o │
 *   │                             │           │n │
 *   │                             │           │  │
 *   └─────────────────────────────┴───────────┴──┘
 *
 * The strip stays visible. Plugin panels open in the shared Swing host; the
 * built-in Plugins screen uses Compose.
 */
object WindowImpl
{
    private val ICON_WIDTH = 52.dp
    private val CONTENT_WIDTH = 256.dp
    private val GRIP_WIDTH = 14.dp
    /** How far past the minimum width a drag must go before it closes the panel. */
    private const val CLOSE_OVERSHOOT_DP = 60

    /** First launch shows the game with NO panel open — user explicitly taps a nav
     *  icon to reveal one. Avoids slamming the plugin list on top of every fresh boot. */
    private val selectedKey = mutableStateOf<String?>(null)
    private val configTarget = mutableStateOf<PluginRow?>(null)

    /**
     * Open a panel by its RuneLite navigation tooltip, including ClientUI.openPanel calls.
     */
    fun showPanel(key: String)
    {
        selectedKey.value = key
        if (key != NAV_KEY_PLUGINS) configTarget.value = null
    }

    /**
     * Hardware/gesture back-button reducer. Always consumes the press once we're booted,
     * so an accidental swipe-back doesn't kill the activity (and the logged-in session
     * with it). Step order matches what the user would intuitively expect: drill OUT of
     * the open config first, then close the panel, then no-op.
     */
    fun handleBack()
    {
        when
        {
            configTarget.value != null -> configTarget.value = null
            selectedKey.value != null -> selectedKey.value = null
            else -> { /* swallow — refuse to exit the activity from in-game */ }
        }
    }

    /** Flipped to true by [net.runelite.mp.AppAndroidKt.ComposeSplash] once the AWT
     *  splash has come and gone. The chrome (icon strip + content panel) stays
     *  hidden until boot completes so users don't see a sidebar pinned beside the
     *  splash during the load. */
    val bootComplete = mutableStateOf(false)

    @Composable
    fun Window(gameContent: @Composable () -> Unit)
    {
        val touch = net.runelite.mp.ui.bridge.TouchSettings.settings.value
        // Chrome (content panel + icon strip) doesn't render at all until
        // the splash dismisses — otherwise the user sees a pinned sidebar
        // floating beside the boot splash during the long initial load.
        // None at all on a watch: the screen is too small to share, and the phone
        // configures it instead (WatchLink / WatchConfigServer).
        val context = androidx.compose.ui.platform.LocalContext.current
        val isWatch = remember { net.runelite.mp.update.UpdateGate.isWatch(context) }
        val showChrome = bootComplete.value && !isWatch
        val panelOpen = showChrome && selectedKey.value != null
        // The icon bar either sits beside the game (solid), floats over the game's right
        // edge (transparent), or is collapsed to a small tab (hidden).
        val navInRow = showChrome && !touch.navHidden && !touch.navTransparent
        val navOverGame = showChrome && !touch.navHidden && touch.navTransparent
        val navTab = showChrome && touch.navHidden
        val onNavSelect: (String?) -> Unit = { key ->
            selectedKey.value = key
            if (key != NAV_KEY_PLUGINS) configTarget.value = null
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Row(Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    gameContent()
                    // Things that float over the right edge of the game, which keeps its full
                    // size: the panel in overlay mode, the transparent icon bar, the hidden-bar tab.
                    if (showChrome && ((panelOpen && touch.panelOverlay) || navOverGame || navTab))
                    {
                        RuneLiteMenuTheme {
                            Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                                if (panelOpen && touch.panelOverlay)
                                {
                                    PanelFrame(widthDp = touch.panelWidthDp, alpha = touch.panelOpacity, modifier = Modifier)
                                }
                                if (navOverGame)
                                {
                                    NavIconStrip(
                                        width = ICON_WIDTH,
                                        selected = selectedKey.value,
                                        onSelect = onNavSelect,
                                        overlayAlpha = touch.navOpacity,
                                    )
                                }
                                if (navTab)
                                {
                                    Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
                                        HiddenNavTab()
                                    }
                                }
                            }
                        }
                    }
                }
                if (showChrome)
                {
                    RuneLiteMenuTheme {
                        if (panelOpen && !touch.panelOverlay)
                        {
                            PanelFrame(widthDp = touch.panelWidthDp, alpha = 1f, modifier = Modifier)
                        }
                        if (navInRow)
                        {
                            NavIconStrip(
                                width = ICON_WIDTH,
                                selected = selectedKey.value,
                                onSelect = onNavSelect,
                            )
                        }
                    }
                }
            }
        }
    }

    /** What is left of a hidden icon bar: a small tab on the right edge. Tap it, or swipe it
     *  to the left, to bring the bar back. */
    @Composable
    private fun HiddenNavTab()
    {
        val shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)
        Box(
            Modifier
                .width(20.dp)
                .height(64.dp)
                .clip(shape)
                .background(RlPalette.DarkerGray.copy(alpha = 0.7f))
                .clickable { net.runelite.mp.ui.bridge.TouchSettings.saveNavHidden(false) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, delta ->
                        change.consume()
                        if (delta < -8f) net.runelite.mp.ui.bridge.TouchSettings.saveNavHidden(false)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("«", color = RlPalette.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }

    /**
     * The open panel plus a grip on its left edge: drag the grip to resize the panel, or
     * swipe it to the right to close the panel. The frame swallows touches on its empty
     * areas so they never fall through to the game underneath in overlay mode.
     */
    @Composable
    private fun PanelFrame(widthDp: Int, alpha: Float, modifier: Modifier)
    {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val dragWidth = remember { mutableStateOf<Float?>(null) }
        val shownWidth = (dragWidth.value ?: widthDp.toFloat())
            .coerceIn(net.runelite.mp.ui.bridge.TouchSettings.MIN_PANEL_WIDTH.toFloat(),
                net.runelite.mp.ui.bridge.TouchSettings.MAX_PANEL_WIDTH.toFloat())
        Row(
            modifier
                .fillMaxHeight()
                .graphicsLayer { this.alpha = alpha }
                .pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final) }
                },
        ) {
            Box(
                Modifier
                    .width(GRIP_WIDTH)
                    .fillMaxHeight()
                    .background(RlPalette.DarkerGray)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragWidth.value = null },
                            onDragEnd = {
                                val raw = dragWidth.value
                                dragWidth.value = null
                                if (raw != null)
                                {
                                    if (raw < net.runelite.mp.ui.bridge.TouchSettings.MIN_PANEL_WIDTH - CLOSE_OVERSHOOT_DP)
                                    {
                                        selectedKey.value = null
                                    }
                                    else
                                    {
                                        net.runelite.mp.ui.bridge.TouchSettings.saveWidth(raw.toInt())
                                    }
                                }
                            },
                            onDragCancel = { dragWidth.value = null },
                        ) { change, delta ->
                            change.consume()
                            val start = dragWidth.value ?: net.runelite.mp.ui.bridge.TouchSettings.current.panelWidthDp.toFloat()
                            // Dragging left widens the panel; dragging right narrows and, past the minimum, closes it.
                            dragWidth.value = start - with(density) { delta.toDp().value }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(4.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(RlPalette.TextDisabled)
                )
            }
            Box(Modifier.width(shownWidth.dp).fillMaxHeight()) {
                ContentPanel()
            }
        }
    }

    @Composable
    private fun ContentPanel()
    {
        val key = selectedKey.value
        when
        {
            key == NAV_KEY_PLUGINS ->
            {
                PluginSidebar(
                    width = CONTENT_WIDTH,
                    onConfigure = { configTarget.value = it },
                )
                // A config opened for one device stays with it: switching between phone
                // and watch closes it rather than showing the other's form.
                val target = configTarget.value?.takeIf { (it.remoteKey != null) == net.runelite.mp.wear.WatchLink.configuring }
                if (target != null)
                {
                    PluginConfigPanelFor(
                        row = target,
                        onBack = {
                            configTarget.value = null
                            MainActivity.hideSystemUI()
                                 },
                    )
                }
            }
            key != null ->
            {
                // Quest-helper gets a native touch panel instead of its rasterised Swing sidebar.
                val isQuestHelper = androidx.compose.runtime.produceState<Boolean?>(null, key) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        net.runelite.mp.ui.panels.QuestHelperTouch.isQuestHelperKey(key)
                    }
                }.value
                when (isQuestHelper)
                {
                    true -> net.runelite.mp.ui.panels.QuestHelperPanelHost(key)
                    false -> net.runelite.mp.ui.panels.PluginPanelWithTouchOption(key)
                    null -> {}
                }
            }
        }
    }
}
