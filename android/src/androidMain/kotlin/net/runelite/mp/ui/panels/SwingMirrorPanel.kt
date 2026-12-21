package net.runelite.mp.ui.panels

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.runelite.client.config.ConfigManager
import net.runelite.client.plugins.mobile.MobileConfig
import net.runelite.client.ui.PluginPanel
import net.runelite.client.util.SwingUtil
import net.runelite.mp.ui.RlPalette
import net.runelite.mp.ui.bridge.NavBarBridge
import net.runelite.mp.ui.bridge.RuneLiteAccess
import java.awt.Component
import java.awt.Container
import java.awt.event.MouseEvent
import java.util.WeakHashMap
import javax.swing.AbstractButton
import javax.swing.ImageIcon
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JProgressBar
import javax.swing.JRadioButton
import javax.swing.JScrollBar
import javax.swing.JScrollPane
import javax.swing.JSeparator
import javax.swing.JToggleButton
import javax.swing.JViewport
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent

/**
 * "Touch view" for any plugin panel: instead of rasterising the desktop Swing layout, it
 * reads the panel's live Swing tree twice a second and redraws it with native Compose
 * controls — readable text, big buttons, real dropdowns and text fields. Rows and columns
 * follow the positions Swing's own layout gave the components, so the structure stays
 * recognisable. Buttons, dropdowns, text fields and clickable rows act on the real Swing
 * components on the EDT, so the plugin behaves exactly as it would on desktop.
 *
 * Plugins with a tuned default (see [defaultTouch]) open in this view; every other panel
 * offers it from a "Touch" button above the original panel.
 */
internal object SwingMirror
{
    /** Panels that open in touch view unless the user picked the original. */
    private val DEFAULT_TOUCH = setOf(
        "com.alchledger.AlchLedgerPanel",
        "com.highalchemytracker.HighAlchemyTrackerPanel",
        "net.runelite.client.plugins.grandexchange.GrandExchangePanel",
    )

    private fun configKey(panelClass: String) = "touchView." + panelClass

    /** Saved choice for this panel class; falls back to [DEFAULT_TOUCH]. Call off the main thread. */
    fun wantsTouch(panelClass: String): Boolean
    {
        val saved = try
        {
            RuneLiteAccess.instance(ConfigManager::class.java)?.getConfiguration(MobileConfig.GROUP, configKey(panelClass))
        }
        catch (_: Throwable) { null }
        return saved?.toBooleanStrictOrNull() ?: (panelClass in DEFAULT_TOUCH)
    }

    fun setTouch(panelClass: String, touch: Boolean)
    {
        Thread {
            try
            {
                RuneLiteAccess.instance(ConfigManager::class.java)
                    ?.setConfiguration(MobileConfig.GROUP, configKey(panelClass), touch.toString())
            }
            catch (t: Throwable) { android.util.Log.w("SwingMirror", "Saving touch view failed", t) }
        }.start()
    }

    fun panelClass(key: String): String? =
        try { NavBarBridge.panel(key)?.javaClass?.name } catch (_: Throwable) { null }
}

// ---------------------------------------------------------------- snapshot model

internal sealed class MNode
internal class MText(val text: String, val color: Int?, val bold: Boolean, val icon: ImageBitmap?, val click: Component?) : MNode()
internal class MButton(val text: String, val checked: Boolean?, val enabled: Boolean, val icon: ImageBitmap?, val ref: AbstractButton) : MNode()
internal class MCombo(val items: List<String>, val selected: Int, val enabled: Boolean, val ref: JComboBox<*>) : MNode()
internal class MField(val text: String, val ref: JTextComponent) : MNode()
internal class MProgress(val text: String, val fraction: Float) : MNode()
internal object MDivider : MNode()
/** Children grouped into visual rows; each row's entries carry their Swing width as weight. */
internal class MBox(val rows: List<List<Pair<MNode, Float>>>, val background: Int?, val click: Component?) : MNode()

private object Snapshotter
{
    private class CachedIcon(val bitmap: ImageBitmap, val made: Long)
    private val icons = WeakHashMap<java.awt.Image, CachedIcon>()

    private fun stripHtml(raw: String?): String =
        (raw ?: "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .trim()

    /** Item icons load asynchronously, so a cached copy is refreshed every few seconds. */
    private fun icon(c: Any?): ImageBitmap?
    {
        val image = ((c as? ImageIcon)?.image as? java.awt.image.BufferedImage) ?: return null
        val now = System.currentTimeMillis()
        icons[image]?.let { if (now - it.made < 4000) return it.bitmap }
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0 || w > 256 || h > 256) return null
        return try
        {
            val pixels = IntArray(w * h)
            image.getRGB(0, 0, w, h, pixels, 0, w)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            bmp.asImageBitmap().also { icons[image] = CachedIcon(it, now) }
        }
        catch (_: Throwable) { null }
    }

    /** A component a plugin made clickable with its own MouseListener (rows, headers, ...). */
    private fun clickTarget(c: Component): Component?
    {
        val own = c.mouseListeners.any { l ->
            val n = l.javaClass.name
            !(n.startsWith("javax.swing.") || n.startsWith("java.awt.") || n.startsWith("net.runelite.awt.") ||
                n.startsWith("sun.") || n.contains("ToolTipManager"))
        }
        return if (own) c else null
    }

    fun snapshot(c: Component): MNode? = node(c, 0)

    private fun node(c: Component, depth: Int): MNode?
    {
        if (!c.isVisible || depth > 40) return null
        return when (c)
        {
            is JScrollBar -> null
            is JSeparator -> MDivider
            is JScrollPane -> c.viewport?.view?.let { node(it, depth + 1) }
            is JViewport -> c.view?.let { node(it, depth + 1) }
            is JComboBox<*> ->
            {
                val items = (0 until c.itemCount).map { stripHtml(c.getItemAt(it)?.toString()) }
                MCombo(items, c.selectedIndex, c.isEnabled, c)
            }
            is JTextComponent ->
                if (c.isEditable) MField(c.text ?: "", c)
                else stripHtml(c.text).takeIf { it.isNotEmpty() }?.let { MText(it, c.foreground?.rgb, false, null, null) }
            is AbstractButton ->
            {
                val checked = if (c is JCheckBox || c is JRadioButton || c is JToggleButton) c.isSelected else null
                val text = stripHtml(c.text).ifEmpty { stripHtml(c.toolTipText) }
                MButton(text, checked, c.isEnabled, icon(c.icon), c)
            }
            is JProgressBar ->
            {
                val range = (c.maximum - c.minimum).coerceAtLeast(1)
                MProgress(stripHtml(c.string), ((c.value - c.minimum).toFloat() / range).coerceIn(0f, 1f))
            }
            is JLabel ->
            {
                val text = stripHtml(c.text)
                val icon = icon(c.icon)
                if (text.isEmpty() && icon == null) null
                else MText(text, c.foreground?.rgb, c.font?.isBold == true, icon, clickTarget(c))
            }
            is Container -> box(c, depth)
            else -> null
        }
    }

    private fun box(c: Container, depth: Int): MNode?
    {
        val kids = c.components.filter { it.isVisible }.mapNotNull { k -> node(k, depth + 1)?.let { k to it } }
        if (kids.isEmpty()) return null
        // Group children whose vertical extents overlap into one visual row, in reading order.
        val sorted = kids.sortedWith(compareBy({ it.first.y }, { it.first.x }))
        val rows = mutableListOf<MutableList<Pair<Component, MNode>>>()
        var rowBottom = Int.MIN_VALUE
        for (k in sorted)
        {
            val comp = k.first
            val top = comp.y
            val height = comp.height.coerceAtLeast(1)
            if (rows.isNotEmpty() && top < rowBottom - 2 && comp.width > 0) rows.last().add(k)
            else { rows.add(mutableListOf(k)); rowBottom = top + height }
            rowBottom = maxOf(rowBottom, top + height)
        }
        val grouped = rows.map { row ->
            row.sortedBy { it.first.x }.map { (comp, n) -> n to comp.width.coerceAtLeast(1).toFloat() }
        }
        val single = grouped.singleOrNull()?.singleOrNull()?.first
        val bg = (c as? JComponent)?.takeIf { it.isOpaque }?.background?.rgb
        val click = clickTarget(c)
        // Collapse plain wrappers so the Compose tree stays shallow.
        if (single != null && click == null && bg == null) return single
        return MBox(grouped, bg, click)
    }
}

/** Desktop sidebar width (PluginPanel.PANEL_WIDTH + scrollbar) the mirrored panel is laid out at. */
private const val MIRROR_LAYOUT_WIDTH = 240

// ---------------------------------------------------------------- EDT actions

private fun onEdt(block: () -> Unit) = SwingUtilities.invokeLater {
    try { block() } catch (t: Throwable) { android.util.Log.w("SwingMirror", "Action failed", t) }
}

private fun clickComponent(c: Component) = onEdt {
    val now = System.currentTimeMillis()
    val x = c.width / 2
    val y = c.height / 2
    for (id in intArrayOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED))
    {
        c.dispatchEvent(MouseEvent(c, id, now, 0, x, y, 1, false, MouseEvent.BUTTON1))
    }
}

// ---------------------------------------------------------------- Compose

/**
 * Content for a plugin panel key: touch view or the original, with a switch between them.
 */
@Composable
internal fun PluginPanelWithTouchOption(key: String)
{
    var panelClass by remember(key) { mutableStateOf<String?>(null) }
    var touch by remember(key) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(key) {
        withContext(Dispatchers.IO) {
            val cls = SwingMirror.panelClass(key)
            panelClass = cls
            touch = cls != null && SwingMirror.wantsTouch(cls)
        }
    }
    val cls = panelClass
    when (touch)
    {
        null -> Box(Modifier.fillMaxSize().background(RlPalette.DarkGray))
        true -> SwingMirrorPanel(key) {
            touch = false
            cls?.let { SwingMirror.setTouch(it, false) }
        }
        false -> Column(Modifier.fillMaxSize()) {
            if (cls != null)
            {
                Row(
                    Modifier.fillMaxWidth().background(RlPalette.DarkerGray).padding(4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    MirrorButton("Touch-weergave", enabled = true) {
                        touch = true
                        SwingMirror.setTouch(cls, true)
                    }
                }
            }
            Box(Modifier.weight(1f)) { PluginPanelHost(key) }
        }
    }
}

@Composable
private fun SwingMirrorPanel(key: String, onClassic: () -> Unit)
{
    var tree by remember(key) { mutableStateOf<MNode?>(null) }
    var failed by remember(key) { mutableStateOf(false) }
    // The panel being mirrored, activated like the Swing host does so it refreshes itself.
    val mounted = remember(key) { arrayOfNulls<PluginPanel>(1) }

    DisposableEffect(key) {
        onDispose {
            val panel = mounted[0]
            mounted[0] = null
            if (panel != null) SwingUtilities.invokeLater {
                try
                {
                    SwingUtil.deactivate(panel)
                    panel.wrappedPanel?.setHostShowing(false)
                }
                catch (_: Throwable) { }
            }
        }
    }

    LaunchedEffect(key) {
        while (true)
        {
            withContext(Dispatchers.IO) {
                var next: MNode? = null
                try
                {
                    SwingUtilities.invokeAndWait {
                        val panel = NavBarBridge.panel(key) ?: return@invokeAndWait
                        val root = panel.wrappedPanel ?: panel
                        if (mounted[0] !== panel)
                        {
                            mounted[0]?.let { old -> SwingUtil.deactivate(old); old.wrappedPanel?.setHostShowing(false) }
                            mounted[0] = panel
                            root.setHostShowing(true)
                            SwingUtil.activate(panel)
                        }
                        // Lay the panel out at desktop sidebar width; rows are read from that layout.
                        root.isVisible = true
                        val height = maxOf(root.preferredSize.height, 600)
                        if (root.width != MIRROR_LAYOUT_WIDTH || root.height != height)
                        {
                            root.setBounds(0, 0, MIRROR_LAYOUT_WIDTH, height)
                        }
                        root.validate()
                        next = Snapshotter.snapshot(root)
                    }
                }
                catch (t: Throwable)
                {
                    android.util.Log.w("SwingMirror", "Snapshot failed for $key", t)
                }
                failed = next == null
                if (next != null) tree = next
            }
            delay(500)
        }
    }

    Column(Modifier.fillMaxSize().background(RlPalette.DarkGray)) {
        Row(
            Modifier.fillMaxWidth().background(RlPalette.DarkerGray).padding(4.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            MirrorButton("Origineel", enabled = true, onClick = onClassic)
        }
        val current = tree
        if (current == null)
        {
            Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                Text(if (failed) "Dit paneel kan niet in touch-weergave." else "Laden...", color = RlPalette.TextSecondary, fontSize = 15.sp)
            }
        }
        else
        {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RenderNode(current)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun swingColor(rgb: Int?): Color? = rgb?.let { Color(it or (0xFF shl 24)) }

/** Swing text colours are tuned for desktop; very dark ones become unreadable on our panel. */
private fun readable(rgb: Int?): Color
{
    val c = swingColor(rgb) ?: return RlPalette.TextPrimary
    val luminance = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
    return if (luminance < 0.35f) RlPalette.TextPrimary else c
}

@Composable
private fun RenderNode(node: MNode, modifier: Modifier = Modifier)
{
    when (node)
    {
        is MText ->
        {
            val base = if (node.click != null) modifier.heightIn(min = 44.dp).clickable { clickComponent(node.click) } else modifier
            Row(base.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                node.icon?.let {
                    Image(it, contentDescription = null, modifier = Modifier.size(28.dp))
                    if (node.text.isNotEmpty()) Spacer(Modifier.width(6.dp))
                }
                if (node.text.isNotEmpty())
                {
                    Text(
                        node.text,
                        color = readable(node.color),
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = if (node.bold) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        is MButton ->
        {
            val label = when (node.checked)
            {
                true -> "☑ " + node.text
                false -> "☐ " + node.text
                null -> node.text
            }
            Box(
                modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (node.checked == true) RlPalette.BrandOrangeDim else RlPalette.MediumGray)
                    .border(1.dp, RlPalette.SurfaceBorder, RoundedCornerShape(6.dp))
                    .clickable(enabled = node.enabled) { onEdt { node.ref.doClick(0) } }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    node.icon?.let {
                        Image(it, contentDescription = node.text.ifEmpty { null }, modifier = Modifier.size(24.dp))
                        if (label.isNotEmpty()) Spacer(Modifier.width(6.dp))
                    }
                    if (label.isNotEmpty())
                        Text(label, color = if (node.enabled) RlPalette.TextPrimary else RlPalette.TextDisabled, fontSize = 15.sp)
                }
            }
        }
        is MCombo ->
        {
            var open by remember { mutableStateOf(false) }
            Box(modifier) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(RlPalette.MediumGray)
                        .border(1.dp, RlPalette.SurfaceBorder, RoundedCornerShape(6.dp))
                        .clickable(enabled = node.enabled) { open = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(node.items.getOrNull(node.selected) ?: "", color = RlPalette.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("▼", color = RlPalette.TextSecondary, fontSize = 13.sp)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    node.items.forEachIndexed { index, item ->
                        DropdownMenuItem(
                            text = { Text(item, fontSize = 16.sp) },
                            onClick = {
                                open = false
                                onEdt { if (index < node.ref.itemCount) node.ref.selectedIndex = index }
                            },
                        )
                    }
                }
            }
        }
        is MField ->
        {
            // Local text while typing; pushed to the Swing field so its listeners (search, filters) run.
            var text by remember(node.ref) { mutableStateOf(node.text) }
            Box(
                modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(RlPalette.MediumGray)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { value ->
                        text = value
                        onEdt { if (node.ref.text != value) node.ref.text = value }
                    },
                    singleLine = true,
                    // The keyboard's search key acts as Enter: fields like the Grand Exchange
                    // search only look up prices from their ActionListener.
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        val value = text
                        onEdt {
                            if (node.ref.text != value) node.ref.text = value
                            (node.ref as? javax.swing.JTextField)?.postActionEvent()
                        }
                    }),
                    textStyle = TextStyle(color = RlPalette.TextPrimary, fontSize = 16.sp),
                    cursorBrush = SolidColor(RlPalette.BrandOrange),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        is MProgress ->
        {
            Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                if (node.text.isNotEmpty()) Text(node.text, color = RlPalette.TextSecondary, fontSize = 13.sp)
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(RlPalette.MediumGray)) {
                    Box(Modifier.fillMaxWidth(node.fraction).height(10.dp).background(RlPalette.BrandOrange))
                }
            }
        }
        MDivider -> Box(modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(RlPalette.DividerSoft))
        is MBox ->
        {
            var m = modifier.fillMaxWidth()
            swingColor(node.background)?.let { m = m.clip(RoundedCornerShape(4.dp)).background(it) }
            if (node.click != null) m = m.heightIn(min = 44.dp).clickable { clickComponent(node.click) }
            Column(m.padding(2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.rows.forEach { row ->
                    if (row.size == 1)
                    {
                        RenderNode(row[0].first, Modifier.fillMaxWidth())
                    }
                    else
                    {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { (child, weight) -> RenderNode(child, Modifier.weight(weight)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MirrorButton(label: String, enabled: Boolean, onClick: () -> Unit)
{
    Box(
        Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(RlPalette.MediumGray)
            .border(1.dp, RlPalette.SurfaceBorder, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = RlPalette.TextPrimary, fontSize = 14.sp)
    }
}
