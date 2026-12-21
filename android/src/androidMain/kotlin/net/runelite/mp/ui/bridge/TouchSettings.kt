package net.runelite.mp.ui.bridge

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import net.runelite.client.config.ConfigManager
import net.runelite.client.plugins.mobile.MobileConfig

/**
 * Mobile → Touch settings, mirrored into Compose state so the window layout and the touch
 * gesture loop read them live. Written from [net.runelite.client.plugins.mobile.MobilePlugin]
 * on start-up and on every config change.
 */
object TouchSettings
{
    data class Settings(
        val panelWidthDp: Int = 256,
        val panelOverlay: Boolean = false,
        val panelOpacity: Float = 0.85f,
        /** 0 = use Android's long-press timeout. */
        val longPressMs: Int = 0,
        val longPressVibrate: Boolean = true,
        /** Icon bar collapsed to a small tab at the right edge. */
        val navHidden: Boolean = false,
        /** Icon bar drawn over the game with a see-through background. */
        val navTransparent: Boolean = false,
        val navOpacity: Float = 0.4f,
        /** Icon tooltips in the order the user dragged them into; unknown icons follow. */
        val navOrder: List<String> = emptyList(),
    )

    const val MIN_PANEL_WIDTH = 200
    const val MAX_PANEL_WIDTH = 480

    val settings = mutableStateOf(Settings())

    /** Read by the gesture loop, which is not composition, so it mirrors [settings]. */
    @Volatile var current = Settings()
        private set

    private val handler by lazy { Handler(Looper.getMainLooper()) }

    fun update(config: MobileConfig)
    {
        val next = Settings(
            panelWidthDp = config.panelWidth().coerceIn(MIN_PANEL_WIDTH, MAX_PANEL_WIDTH),
            panelOverlay = config.panelOverlay(),
            panelOpacity = config.panelOpacity().coerceIn(40, 100) / 100f,
            longPressMs = config.longPressMs().coerceIn(0, 1500),
            longPressVibrate = config.longPressVibrate(),
            navHidden = config.navHidden(),
            navTransparent = config.navTransparent(),
            navOpacity = config.navOpacity().coerceIn(0, 100) / 100f,
            navOrder = decodeOrder(config.navOrder()),
        )
        current = next
        handler.post { settings.value = next }
    }

    private const val ORDER_SEPARATOR = "|"

    private fun decodeOrder(raw: String?): List<String> =
        raw.orEmpty().split(ORDER_SEPARATOR).filter { it.isNotEmpty() }

    /** Saves a width picked by dragging the panel edge (applies through [update]). */
    fun saveWidth(widthDp: Int)
    {
        val width = widthDp.coerceIn(MIN_PANEL_WIDTH, MAX_PANEL_WIDTH)
        store(current.copy(panelWidthDp = width), "panelWidth", width.toString())
    }

    /** Hides or shows the icon bar from the bar itself (applies through [update]). */
    fun saveNavHidden(hidden: Boolean)
    {
        store(current.copy(navHidden = hidden), "navHidden", hidden.toString())
    }

    /** Saves the icon order after a long-press drag. Call on the main thread. */
    fun saveNavOrder(order: List<String>)
    {
        val clean = order.filter { it.isNotEmpty() && !it.contains(ORDER_SEPARATOR) }
        store(current.copy(navOrder = clean), "navOrder", clean.joinToString(ORDER_SEPARATOR))
    }

    private fun store(next: Settings, key: String, value: String)
    {
        current = next
        settings.value = next
        Thread {
            try
            {
                RuneLiteAccess.instance(ConfigManager::class.java)
                    ?.setConfiguration(MobileConfig.GROUP, key, value)
            }
            catch (t: Throwable)
            {
                android.util.Log.w("TouchSettings", "Saving $key failed", t)
            }
        }.start()
    }
}
