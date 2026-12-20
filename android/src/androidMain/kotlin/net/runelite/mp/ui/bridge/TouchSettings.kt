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
        )
        current = next
        handler.post { settings.value = next }
    }

    /** Saves a width picked by dragging the panel edge (applies through [update]). */
    fun saveWidth(widthDp: Int)
    {
        val width = widthDp.coerceIn(MIN_PANEL_WIDTH, MAX_PANEL_WIDTH)
        val next = current.copy(panelWidthDp = width)
        current = next
        settings.value = next
        Thread {
            try
            {
                RuneLiteAccess.instance(ConfigManager::class.java)
                    ?.setConfiguration(MobileConfig.GROUP, "panelWidth", width.toString())
            }
            catch (t: Throwable)
            {
                android.util.Log.w("TouchSettings", "Saving panel width failed", t)
            }
        }.start()
    }
}
