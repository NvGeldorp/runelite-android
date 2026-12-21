package net.runelite.mp.hd

import android.util.Log
import net.runelite.api.Client
import net.runelite.api.GameState
import net.runelite.client.config.ConfigManager
import net.runelite.client.plugins.PluginManager
import net.runelite.client.plugins.mobile.MobileConfig
import net.runelite.mp.ui.bridge.RuneLiteAccess
import rs117.hd.HdPlugin
import rs117.hd.HdPluginConfig

/**
 * Mobile → 117 HD → Auto quality. While 117 HD renders, watches the client's FPS and moves
 * along a ladder of 117 HD presets until the phone holds the target frame rate: down when it
 * falls short, and carefully back up when there is headroom. A level that proved too heavy
 * becomes a ceiling for a while, so the quality doesn't keep bouncing.
 *
 * Only the settings in [LEVELS] are touched; everything else stays the user's. Draw distance is
 * deliberately not among them: it changes what you can see, not just how good it looks, so it
 * stays whatever the user set in 117 HD.
 */
internal object HdAutoQuality
{
    private const val TAG = "HdAutoQuality"
    private const val SAMPLE_MS = 1000L
    /** Scene reloads and shader compiles after a change make the first seconds unrepresentative. */
    private const val SETTLE_MS = 15_000L
    private const val WINDOW = 10
    private const val CEILING_MS = 10 * 60_000L
    private const val UP_AFTER_MS = 45_000L

    /** Lightest to heaviest. Values are 117 HD config keys and enum names. */
    private val LEVELS: List<Map<String, String>> = listOf(
        mapOf("sceneResolutionScale" to "25", "antiAliasingMode" to "DISABLED", "shadowMode" to "OFF",
            "shadowResolution" to "RES_1024", "dynamicLights" to "NONE"),
        mapOf("sceneResolutionScale" to "35", "antiAliasingMode" to "DISABLED", "shadowMode" to "FAST",
            "shadowResolution" to "RES_1024", "dynamicLights" to "NONE"),
        mapOf("sceneResolutionScale" to "50", "antiAliasingMode" to "MSAA_2", "shadowMode" to "DETAILED",
            "shadowResolution" to "RES_1024", "dynamicLights" to "NONE"),
        mapOf("sceneResolutionScale" to "65", "antiAliasingMode" to "MSAA_2", "shadowMode" to "DETAILED",
            "shadowResolution" to "RES_2048", "dynamicLights" to "FEW"),
        mapOf("sceneResolutionScale" to "80", "antiAliasingMode" to "MSAA_4", "shadowMode" to "DETAILED",
            "shadowResolution" to "RES_2048", "dynamicLights" to "FEW"),
        mapOf("sceneResolutionScale" to "100", "antiAliasingMode" to "MSAA_4", "shadowMode" to "DETAILED",
            "shadowResolution" to "RES_4096", "dynamicLights" to "SOME"),
    )
    private const val LEVEL_KEY = "hdAutoLevel"

    @Volatile private var started = false

    fun start(pm: PluginManager, config: ConfigManager)
    {
        if (started) return
        started = true
        Thread({ loop(pm, config) }, "hd-auto-quality").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun loop(pm: PluginManager, config: ConfigManager)
    {
        val samples = ArrayDeque<Int>()
        var level = config.getConfiguration(MobileConfig.GROUP, LEVEL_KEY)?.toIntOrNull()?.coerceIn(0, LEVELS.lastIndex) ?: -1
        var lastChange = 0L
        var goodSince = 0L
        var ceiling = LEVELS.lastIndex
        var ceilingUntil = 0L
        val mobile = config.getConfig(MobileConfig::class.java)
        while (true)
        {
            try
            {
                Thread.sleep(SAMPLE_MS)
                val hd = pm.plugins.firstOrNull { it is HdPlugin }
                val client = RuneLiteAccess.instance(Client::class.java)
                if (!mobile.hdAutoQuality() || hd == null || !pm.isPluginActive(hd) || client == null ||
                    client.gameState != GameState.LOGGED_IN)
                {
                    samples.clear(); goodSince = 0L
                    continue
                }
                val now = System.currentTimeMillis()
                if (level < 0)
                {
                    // First run: start in the middle of the ladder.
                    level = 2
                    apply(config, level)
                    lastChange = now
                }
                if (now - lastChange < SETTLE_MS) { samples.clear(); continue }
                if (now > ceilingUntil) ceiling = LEVELS.lastIndex

                samples.addLast(client.getFPS())
                if (samples.size > WINDOW) samples.removeFirst()
                if (samples.size < WINDOW) continue
                val average = samples.average()
                val target = mobile.hdTargetFps().coerceIn(15, 120)

                when
                {
                    average < target - 3 && level > 0 ->
                    {
                        // Too heavy: step down, and don't come back to this level for a while.
                        ceiling = level - 1
                        ceilingUntil = now + CEILING_MS
                        level--
                        Log.i(TAG, "avg ${"%.1f".format(average)} fps < $target: down to level $level")
                        apply(config, level)
                        lastChange = now; samples.clear(); goodSince = 0L
                    }
                    average >= target - 1 && level < ceiling ->
                    {
                        // Holding the target: after a while, try one level up. If that turns out
                        // too heavy, the rule above steps back and sets the ceiling.
                        if (goodSince == 0L) goodSince = now
                        if (now - goodSince >= UP_AFTER_MS)
                        {
                            level++
                            Log.i(TAG, "avg ${"%.1f".format(average)} fps >= $target: up to level $level")
                            apply(config, level)
                            lastChange = now; samples.clear(); goodSince = 0L
                        }
                    }
                    else -> goodSince = 0L
                }
            }
            catch (_: InterruptedException) { return }
            catch (t: Throwable) { Log.w(TAG, "auto quality step failed", t) }
        }
    }

    private fun apply(config: ConfigManager, level: Int)
    {
        for ((key, value) in LEVELS[level])
        {
            if (config.getConfiguration(HdPluginConfig.CONFIG_GROUP, key) != value)
                config.setConfiguration(HdPluginConfig.CONFIG_GROUP, key, value)
        }
        config.setConfiguration(MobileConfig.GROUP, LEVEL_KEY, level.toString())
    }
}
