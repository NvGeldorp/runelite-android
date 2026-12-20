package net.runelite.mp.ui.panels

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.runelite.mp.ui.RlPalette
import net.runelite.mp.ui.bridge.RuneLiteAccess
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Touch-first replacement for quest-helper's Swing sidebar.
 *
 * The Swing panel is a desktop layout rasterised through the AWT bridge at ~10 Hz, which
 * stutters on a phone and has tiny tap targets. This panel reads the running quest-helper
 * plugin's state by reflection (its classes live in the hub plugin's own class loader, so
 * there is no compile-time reference) on the client thread, and draws it natively.
 * Quest-helper keeps doing all the work: step logic, overlays, arrows and highlights.
 *
 * Anything this panel cannot read falls back to the original Swing panel, and the user
 * can switch to it at any time with the "Origineel" button.
 */
internal object QuestHelperTouch
{
    const val PLUGIN_CLASS = "com.questhelper.QuestHelperPlugin"
    private const val PANEL_CLASS = "com.questhelper.panel.QuestHelperPanel"

    /** Session-wide choice between this panel and the original Swing one. */
    var useClassic by mutableStateOf(false)

    /** True when the nav key belongs to quest-helper's sidebar. Call off the main thread. */
    fun isQuestHelperKey(key: String): Boolean =
        try { net.runelite.mp.ui.bridge.NavBarBridge.panel(key)?.javaClass?.name == PANEL_CLASS }
        catch (_: Throwable) { false }

    fun plugin(): Any? = RuneLiteAccess.registeredPluginByName(PLUGIN_CLASS)

    /** Set after a filter change so the quest list is re-read on the next poll. */
    @Volatile var listDirty = false
}

internal data class QhRequirement(val text: String, val met: Boolean?)
internal data class QhStep(val text: String, val current: Boolean)
internal data class QhSection(val header: String, val steps: List<QhStep>, val current: Boolean)
internal data class QhQuestRow(val name: String, val state: String, val helper: Any)
internal data class QhOption(val value: String, val label: String)
internal data class QhDropdown(val key: String, val title: String, val options: List<QhOption>, val selected: String?)
/** state: 0 = not filtered, 1 = hide quests needing/rewarding the skill, 2 = only quests rewarding it. */
internal data class QhSkill(val name: String, val state: Int, val icon: androidx.compose.ui.graphics.ImageBitmap?)
internal data class QhPicker(
    val sections: List<Pair<String?, List<QhQuestRow>>>,
    val dropdowns: List<QhDropdown>,
    val skills: List<QhSkill>,
    val showCompleted: Boolean,
)

internal data class QhSnapshot(
    val questName: String,
    val stepText: List<String>,
    val dialogChoices: List<String>,
    val stepRequirements: List<QhRequirement>,
    val itemRequirements: List<QhRequirement>,
    val generalRequirements: List<QhRequirement>,
    val sections: List<QhSection>,
)

/** Reflection helpers. Lombok getters on quest-helper classes are all public. */
private object Refl
{
    fun call(target: Any?, name: String, vararg args: Any?): Any?
    {
        if (target == null) return null
        val method = target.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == args.size }
            ?: return null
        return try { method.invoke(target, *args) } catch (_: Throwable) { null }
    }

    fun list(value: Any?): List<Any> = (value as? Collection<*>)?.filterNotNull().orEmpty()

    fun strings(value: Any?): List<String> = when (value)
    {
        is String -> listOf(value)
        is Collection<*> -> value.filterIsInstance<String>()
        else -> emptyList()
    }
}

/** Runs [block] on RuneLite's client thread and waits for it (max ~1.5 s). */
private fun <T> onClientThread(block: () -> T): T?
{
    val clientThread = RuneLiteAccess.instance(net.runelite.client.callback.ClientThread::class.java) ?: return null
    var result: T? = null
    val done = CountDownLatch(1)
    clientThread.invoke(Runnable {
        try { result = block() } catch (_: Throwable) { } finally { done.countDown() }
    })
    done.await(1500, TimeUnit.MILLISECONDS)
    return result
}

private fun cleanText(raw: String): String =
    raw.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "")
        .trim()

private fun readRequirements(value: Any?, client: Any?): List<QhRequirement> =
    Refl.list(value).mapNotNull { req ->
        val text = (Refl.call(req, "getDisplayText") as? String)?.let(::cleanText).orEmpty()
        if (text.isBlank()) return@mapNotNull null
        val met = Refl.call(req, "check", client) as? Boolean
        QhRequirement(text, met)
    }

private fun readSnapshot(plugin: Any): QhSnapshot?
{
    val helper = Refl.call(plugin, "getSelectedQuest") ?: return null
    val client = Refl.call(plugin, "getClient")
    val name = (Refl.call(helper, "getDisplayedQuestName") as? String)
        ?: (Refl.call(Refl.call(helper, "getQuest"), "getName") as? String)
        ?: "Quest"
    val active = Refl.call(Refl.call(helper, "getCurrentStep"), "getActiveStep")

    val stepText = Refl.strings(Refl.call(active, "getText")).map(::cleanText).filter { it.isNotBlank() }
    val choices = Refl.list(Refl.call(Refl.call(active, "getChoices"), "getChoices"))
        .mapNotNull { (Refl.call(it, "getChoice") as? String)?.let(::cleanText) }
        .filter { it.isNotBlank() }
        .distinct()

    val sections = Refl.list(Refl.call(helper, "getPanels")).mapNotNull { panel ->
        val hide = Refl.call(panel, "getHideCondition")
        if (hide != null && Refl.call(hide, "check", client) == true) return@mapNotNull null
        val header = (Refl.call(panel, "getHeader") as? String)?.let(::cleanText).orEmpty()
        val steps = Refl.list(Refl.call(panel, "getSteps")).map { step ->
            val text = Refl.strings(Refl.call(step, "getText")).joinToString("\n").let(::cleanText)
            val isCurrent = active != null && (step === active ||
                Refl.call(step, "containsSteps", active, HashSet<Any>()) == true)
            QhStep(text, isCurrent)
        }.filter { it.text.isNotBlank() }
        val current = active != null && (Refl.call(panel, "contains", active) == true || steps.any { it.current })
        QhSection(header, steps, current)
    }

    return QhSnapshot(
        questName = name,
        stepText = stepText,
        dialogChoices = choices,
        stepRequirements = readRequirements(Refl.call(active, "getRequirements"), client),
        itemRequirements = readRequirements(Refl.call(helper, "getItemRequirements"), client),
        generalRequirements = readRequirements(Refl.call(helper, "getGeneralRequirements"), client),
        sections = sections,
    )
}

private const val QH_GROUP = "questhelper"
private const val QH_VARS_GROUP = "questhelpervars"

private fun titleCase(name: String): String =
    name.lowercase().split('_').joinToString(" ").replaceFirstChar { it.uppercase() }

private val skillIcons = HashMap<String, androidx.compose.ui.graphics.ImageBitmap?>()

private fun skillIcon(skill: net.runelite.api.Skill): androidx.compose.ui.graphics.ImageBitmap? =
    skillIcons.getOrPut(skill.name) {
        try
        {
            val img = RuneLiteAccess.instance(net.runelite.client.game.SkillIconManager::class.java)
                ?.getSkillImage(skill, false) ?: return@getOrPut null
            val px = IntArray(img.width * img.height)
            img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
            val bmp = android.graphics.Bitmap.createBitmap(img.width, img.height, android.graphics.Bitmap.Config.ARGB_8888)
            bmp.setPixels(px, 0, img.width, 0, 0, img.width, img.height)
            bmp.asImageBitmap()
        }
        catch (_: Throwable) { null }
    }

private fun staticCall(loader: ClassLoader, cls: String, method: String, vararg args: Any?): Any? =
    try
    {
        val c = loader.loadClass(cls)
        val m = c.methods.firstOrNull { it.name == method && it.parameterCount == args.size && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        m?.invoke(null, *args)
    }
    catch (_: Throwable) { null }

/**
 * Same pipeline as quest-helper's QuestManager.updateQuestList: its filter, difficulty,
 * completed-quests, skill/reward/league filters and ordering, grouped in its sections.
 */
@Suppress("UNCHECKED_CAST")
private fun readPicker(plugin: Any): QhPicker
{
    val loader = plugin.javaClass.classLoader!!
    val client = Refl.call(plugin, "getClient")
    val config = Refl.call(plugin, "getConfig")
    val configManager = Refl.call(plugin, "getConfigManager") as? net.runelite.client.config.ConfigManager
    val dev = Refl.call(plugin, "isDeveloperMode") == true

    val filter = Refl.call(config, "filterListBy") as? java.util.function.Predicate<Any>
    val difficulty = Refl.call(config, "difficulty") as? java.util.function.Predicate<Any>
    val ordering = Refl.call(config, "orderListBy")
    val helpers = Refl.list(staticCall(loader, "com.questhelper.questinfo.QuestHelperQuest", "getQuestHelpers", dev))
    fun passes(cls: String, method: String, h: Any) = staticCall(loader, cls, method, h) != false
    val filtered = helpers.filter { h ->
        (filter?.test(h) != false) && (difficulty?.test(h) != false) &&
            passes("com.questhelper.questhelpers.QuestDetails", "showCompletedQuests", h) &&
            passes("com.questhelper.config.SkillFiltering", "passesSkillFilter", h) &&
            passes("com.questhelper.config.RewardFiltering", "passesRewardFilter", h) &&
            passes("com.questhelper.config.LeagueFiltering", "passesLeagueFilter", h)
    }.let { list -> (ordering as? Comparator<Any>)?.let { list.sortedWith(it) } ?: list }

    fun row(h: Any): QhQuestRow?
    {
        val quest = Refl.call(h, "getQuest") ?: return null
        val name = (Refl.call(h, "getDisplayedQuestName") ?: Refl.call(quest, "getName")) as? String ?: return null
        val state = (Refl.call(quest, "getState", client, configManager) ?: Refl.call(quest, "getState", client))?.toString() ?: "NOT_STARTED"
        return QhQuestRow(name, state, h)
    }

    val sectionFilters = (Refl.call(ordering, "getSections") as? Array<*>)?.filterNotNull().orEmpty()
    val sections = if (sectionFilters.isEmpty()) listOf(null to filtered.mapNotNull(::row))
    else sectionFilters.mapNotNull { f ->
        val pred = f as? java.util.function.Predicate<Any> ?: return@mapNotNull null
        val rows = filtered.filter { pred.test(it) }.mapNotNull(::row)
        if (rows.isEmpty()) null else (Refl.call(f, "getDisplayName") as? String) to rows
    }

    fun enumOptions(cls: String, only: Array<*>? = null): List<QhOption>
    {
        val values = only?.toList() ?: try { loader.loadClass(cls).enumConstants?.toList() } catch (_: Throwable) { null } ?: emptyList()
        return values.filterNotNull().map { v ->
            val name = (v as Enum<*>).name
            QhOption(name, (Refl.call(v, "getDisplayName") as? String) ?: titleCase(name))
        }
    }
    val dropdowns = listOf(
        QhDropdown("filterListBy", "Filter",
            enumOptions("com.questhelper.QuestHelperConfig\$QuestFilter",
                staticCall(loader, "com.questhelper.QuestHelperConfig\$QuestFilter", "displayFilters") as? Array<*>),
            (Refl.call(config, "filterListBy") as? Enum<*>)?.name),
        QhDropdown("questDifficulty", "Moeilijkheid",
            enumOptions("com.questhelper.questhelpers.QuestDetails\$Difficulty"),
            (Refl.call(config, "difficulty") as? Enum<*>)?.name),
        QhDropdown("orderListBy", "Volgorde",
            enumOptions("com.questhelper.QuestHelperConfig\$QuestOrdering"),
            (ordering as? Enum<*>)?.name),
    )

    val skills = net.runelite.api.Skill.values().map { skill ->
        val n = skill.getName()
        val state = when
        {
            configManager?.getConfiguration(QH_VARS_GROUP, "skillfilter$n") == "true" -> 1
            configManager?.getConfiguration(QH_VARS_GROUP, "rewardfilter$n") == "true" -> 2
            else -> 0
        }
        QhSkill(n, state, skillIcon(skill))
    }
    return QhPicker(sections, dropdowns, skills, Refl.call(config, "showCompletedQuests") == true)
}

private fun startQuest(plugin: Any, row: QhQuestRow)
{
    val manager = Refl.call(plugin, "getQuestManager") ?: return
    Refl.call(manager, "startUpQuest", row.helper, false)
}

private fun setQhConfig(group: String, key: String, value: String)
{
    Thread {
        try { RuneLiteAccess.instance(net.runelite.client.config.ConfigManager::class.java)?.setConfiguration(group, key, value) }
        catch (t: Throwable) { android.util.Log.w("QuestHelperTouch", "Config $key failed", t) }
    }.start()
}

/** Same cycle as quest-helper's skill buttons: off → hide quests with the skill → only quests rewarding it → off. */
private fun cycleSkill(skill: QhSkill)
{
    when (skill.state)
    {
        0 -> setQhConfig(QH_VARS_GROUP, "skillfilter${skill.name}", "true")
        1 -> { setQhConfig(QH_VARS_GROUP, "skillfilter${skill.name}", "false"); setQhConfig(QH_VARS_GROUP, "rewardfilter${skill.name}", "true") }
        else -> setQhConfig(QH_VARS_GROUP, "rewardfilter${skill.name}", "false")
    }
}

private fun stopQuest(plugin: Any)
{
    val manager = Refl.call(plugin, "getQuestManager") ?: return
    onClientThread { Refl.call(manager, "shutDownQuest", true) }
}

/**
 * Entry point used by the content area. Shows the touch panel for quest-helper, or the
 * original Swing panel when the user picked it or the plugin cannot be read.
 */
@Composable
internal fun QuestHelperPanelHost(key: String)
{
    if (QuestHelperTouch.useClassic)
    {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().background(RlPalette.DarkerGray).padding(6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                SmallButton("Touch-paneel") { QuestHelperTouch.useClassic = false }
            }
            Box(Modifier.weight(1f)) { PluginPanelHost(key) }
        }
        return
    }
    QuestHelperTouchPanel()
}

@Composable
private fun QuestHelperTouchPanel()
{
    var snapshot by remember { mutableStateOf<QhSnapshot?>(null) }
    var picker by remember { mutableStateOf<QhPicker?>(null) }
    var pluginMissing by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        var listAge = Long.MAX_VALUE / 2
        while (true)
        {
            withContext(Dispatchers.IO) {
                val plugin = QuestHelperTouch.plugin()
                pluginMissing = plugin == null
                if (plugin != null)
                {
                    val snap = onClientThread { readSnapshot(plugin) }
                    snapshot = snap
                    // The quest list only matters while no quest runs; refresh it every 3 s, or
                    // right away after a filter changed.
                    if (snap == null && (listAge > 3_000 || QuestHelperTouch.listDirty))
                    {
                        QuestHelperTouch.listDirty = false
                        picker = onClientThread { readPicker(plugin) } ?: picker
                        listAge = 0
                    }
                }
                loaded = true
            }
            // Poll quickly for a moment after a filter change (the config write is async).
            repeat(6) { if (!QuestHelperTouch.listDirty) delay(100) }
            listAge += 600
        }
    }

    Column(Modifier.fillMaxSize().background(RlPalette.DarkGray)) {
        Header(
            title = snapshot?.questName ?: "Quest Helper",
            onClose = if (snapshot != null) ({ QuestHelperTouch.plugin()?.let { p -> Thread { stopQuest(p) }.start() } }) else null,
        )
        when
        {
            !loaded -> Message("Laden...")
            pluginMissing -> Message("Quest Helper staat niet aan. Zet hem aan in de Plugin Hub of bij Plugins.")
            snapshot != null -> ActiveQuest(snapshot!!)
            else -> QuestPicker(picker)
        }
    }
}

@Composable
private fun Header(title: String, onClose: (() -> Unit)?)
{
    Row(
        Modifier.fillMaxWidth().background(RlPalette.DarkerGray).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = RlPalette.BrandOrange,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            maxLines = 2,
        )
        if (onClose != null)
        {
            SmallButton("Stop") { onClose() }
            Spacer(Modifier.width(6.dp))
        }
        SmallButton("Origineel") { QuestHelperTouch.useClassic = true }
    }
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit)
{
    Box(
        Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(RlPalette.MediumGray)
            .border(1.dp, RlPalette.SurfaceBorder, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = RlPalette.TextPrimary, fontSize = 14.sp)
    }
}

@Composable
private fun Message(text: String)
{
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        Text(text, color = RlPalette.TextSecondary, fontSize = 15.sp)
    }
}

@Composable
private fun ActiveQuest(snap: QhSnapshot)
{
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var showOverview by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(
                Modifier
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(RlPalette.Surface)
                    .border(2.dp, RlPalette.BrandOrange, RoundedCornerShape(8.dp))
                    .padding(12.dp),
            ) {
                Text("HUIDIGE STAP", color = RlPalette.BrandOrange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                val text = snap.stepText.ifEmpty { listOf("Geen stap actief. Loop naar het startpunt of open de quest.") }
                text.forEach { line ->
                    Text(line, color = RlPalette.TextPrimary, fontSize = 17.sp, lineHeight = 23.sp)
                    Spacer(Modifier.height(4.dp))
                }
                if (snap.dialogChoices.isNotEmpty())
                {
                    Spacer(Modifier.height(6.dp))
                    Text("Kies in het gesprek:", color = RlPalette.TextSecondary, fontSize = 13.sp)
                    snap.dialogChoices.forEach { choice ->
                        Text("• $choice", color = Color(0xFFFFE082), fontSize = 15.sp)
                    }
                }
                if (snap.stepRequirements.isNotEmpty())
                {
                    Spacer(Modifier.height(8.dp))
                    Text("Nodig voor deze stap:", color = RlPalette.TextSecondary, fontSize = 13.sp)
                    snap.stepRequirements.forEach { RequirementLine(it) }
                }
            }
        }

        item {
            Row(Modifier.padding(horizontal = 8.dp)) {
                SmallButton(if (showOverview) "Verberg benodigdheden" else "Alle benodigdheden") { showOverview = !showOverview }
            }
        }
        if (showOverview)
        {
            item {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    if (snap.itemRequirements.isNotEmpty())
                    {
                        Text("Items", color = RlPalette.BrandOrange, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        snap.itemRequirements.forEach { RequirementLine(it) }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (snap.generalRequirements.isNotEmpty())
                    {
                        Text("Vereisten", color = RlPalette.BrandOrange, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        snap.generalRequirements.forEach { RequirementLine(it) }
                    }
                    if (snap.itemRequirements.isEmpty() && snap.generalRequirements.isEmpty())
                    {
                        Text("Geen benodigdheden.", color = RlPalette.TextSecondary, fontSize = 14.sp)
                    }
                }
            }
        }

        itemsIndexed(snap.sections) { _, section ->
            val id = section.header
            val open = expanded[id] ?: section.current
            Column(
                Modifier
                    .padding(horizontal = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (section.current) RlPalette.MediumGray else RlPalette.DarkerGray),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { expanded[id] = !open }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        section.header.ifBlank { "Stappen" },
                        color = if (section.current) RlPalette.BrandOrange else RlPalette.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(if (open) "▲" else "▼", color = RlPalette.TextSecondary, fontSize = 13.sp)
                }
                if (open)
                {
                    section.steps.forEach { step ->
                        Text(
                            step.text,
                            color = if (step.current) RlPalette.TextPrimary else RlPalette.TextSecondary,
                            fontSize = if (step.current) 15.sp else 14.sp,
                            fontWeight = if (step.current) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (step.current) RlPalette.BrandOrangeDim else Color.Transparent)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun RequirementLine(req: QhRequirement)
{
    val (mark, color) = when (req.met)
    {
        true -> "✓" to RlPalette.OkGreen
        false -> "✗" to RlPalette.DangerRed
        null -> "•" to RlPalette.TextSecondary
    }
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(mark, color = color, fontSize = 15.sp, modifier = Modifier.width(20.dp))
        Text(req.text, color = if (req.met == false) RlPalette.TextPrimary else RlPalette.TextSecondary, fontSize = 15.sp)
    }
}

@Composable
private fun QuestPicker(picker: QhPicker?)
{
    var query by remember { mutableStateOf("") }
    var stateFilter by remember { mutableStateOf("ALL") }
    var showSkills by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf<String?>(null) }

    if (picker == null)
    {
        Message("Questlijst laden... Log in als dit lang duurt.")
        return
    }

    fun changed(group: String, key: String, value: String)
    {
        setQhConfig(group, key, value)
        QuestHelperTouch.listDirty = true
    }

    LazyColumn(Modifier.fillMaxSize()) {
        // Quest-helper's own dropdowns: filter, difficulty and ordering.
        item {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                picker.dropdowns.forEach { dd ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(dd.title, color = RlPalette.TextSecondary, fontSize = 14.sp, modifier = Modifier.width(96.dp))
                        Dropdown(dd, Modifier.weight(1f)) { value -> changed(QH_GROUP, dd.key, value) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(if (showSkills) "Skill-filter ▲" else "Skill-filter ▼", picker.skills.any { it.state != 0 }) { showSkills = !showSkills }
                    FilterChip("Voltooide tonen", picker.showCompleted) {
                        changed(QH_GROUP, "showCompletedQuests", (!picker.showCompleted).toString())
                    }
                }
            }
        }
        if (showSkills)
        {
            item {
                Column(Modifier.padding(horizontal = 8.dp)) {
                    Text("Tik: grijs = alles · rood = quests met deze skill verbergen · groen = alleen quests die xp geven",
                        color = RlPalette.TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    picker.skills.chunked(6).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { skill -> SkillButton(skill, Modifier.weight(1f)) { cycleSkill(skill); QuestHelperTouch.listDirty = true } }
                            repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(8.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(RlPalette.MediumGray)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    if (query.isEmpty()) Text("Zoek een quest...", color = RlPalette.TextDisabled, fontSize = 16.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = RlPalette.TextPrimary, fontSize = 16.sp),
                        cursorBrush = SolidColor(RlPalette.BrandOrange),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL" to "Alles", "IN_PROGRESS" to "Bezig", "NOT_STARTED" to "Nieuw", "FINISHED" to "Klaar").forEach { (value, label) ->
                        FilterChip(label, stateFilter == value) { stateFilter = value }
                    }
                }
            }
        }
        picker.sections.forEach { (header, rows) ->
            val shown = rows.filter {
                (stateFilter == "ALL" || it.state == stateFilter) && (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true))
            }
            if (shown.isEmpty()) return@forEach
            if (header != null)
            {
                item {
                    Text(header, color = RlPalette.BrandOrange, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().background(RlPalette.DarkerGray).padding(horizontal = 14.dp, vertical = 10.dp))
                }
            }
            itemsIndexed(shown) { _, row ->
                val stateColor = when (row.state)
                {
                    "FINISHED" -> RlPalette.OkGreen
                    "IN_PROGRESS" -> Color(0xFFFFE082)
                    else -> RlPalette.TextPrimary
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable {
                            starting = row.name
                            QuestHelperTouch.plugin()?.let { startQuest(it, row) }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(row.name, color = stateColor, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(if (starting == row.name) "starten..." else "›", color = RlPalette.TextSecondary, fontSize = if (starting == row.name) 13.sp else 22.sp)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(RlPalette.DividerSoft))
            }
        }
        if (picker.sections.all { it.second.isEmpty() })
        {
            item { Message("Geen quests met deze filters.") }
        }
    }
}

@Composable
private fun Dropdown(dd: QhDropdown, modifier: Modifier, onPick: (String) -> Unit)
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
                .clickable { open = true }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(dd.options.firstOrNull { it.value == dd.selected }?.label ?: "-", color = RlPalette.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text("▼", color = RlPalette.TextSecondary, fontSize = 13.sp)
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            dd.options.forEach { option ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(option.label, fontSize = 16.sp) },
                    onClick = { open = false; onPick(option.value) },
                )
            }
        }
    }
}

@Composable
private fun SkillButton(skill: QhSkill, modifier: Modifier, onClick: () -> Unit)
{
    val bg = when (skill.state)
    {
        1 -> Color(0xFF7A2A2A)
        2 -> Color(0xFF2A6A2A)
        else -> RlPalette.MediumGray
    }
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val icon = skill.icon
        if (icon != null) androidx.compose.foundation.Image(icon, contentDescription = skill.name, modifier = Modifier.height(26.dp).width(26.dp))
        else Text(skill.name.take(3), color = RlPalette.TextPrimary, fontSize = 12.sp)
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit)
{
    Box(
        Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) RlPalette.BrandOrangeDim else RlPalette.MediumGray)
            .border(1.dp, if (selected) RlPalette.BrandOrange else RlPalette.SurfaceBorder, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = RlPalette.TextPrimary, fontSize = 14.sp)
    }
}
