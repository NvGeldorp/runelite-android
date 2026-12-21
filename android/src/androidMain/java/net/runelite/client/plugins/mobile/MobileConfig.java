package net.runelite.client.plugins.mobile;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup(MobileConfig.GROUP)
public interface MobileConfig extends Config
{
	String GROUP = "mobile";
	String SIDEBAR_SCALE = "sidebarScale";

	@ConfigItem(keyName = "forceVertical", name = "Force vertical",
		description = "Keep the app in portrait orientation. Disable to return to landscape.", position = 2)
	default boolean forceVertical() { return false; }

	@ConfigItem(
		keyName = "invertChat",
		name = "Invert chat",
		description = "Open chat downwards with chat buttons above it and split private messages below.",
		position = 3
	)
	default boolean invertChat()
	{
		return false;
	}

	@ConfigItem(keyName = "inventoryScale", name = "Inventory scale", description = "Saved pinch size", hidden = true)
	default int inventoryScale() { return 100; }

	@ConfigItem(keyName = "chatScale", name = "Chat scale", description = "Saved pinch size", hidden = true)
	default int chatScale() { return 100; }

	@ConfigItem(keyName = "minimapScale", name = "Minimap scale", description = "Saved pinch size", hidden = true)
	default int minimapScale() { return 100; }

	@ConfigItem(keyName = "staticTabsScale", name = "Static tabs scale", description = "Saved pinch size", hidden = true)
	default int staticTabsScale() { return 100; }

	@ConfigItem(keyName = "movableTabsScale", name = "Movable tabs scale", description = "Saved pinch size", hidden = true)
	default int movableTabsScale() { return 100; }


	@ConfigSection(name = "Touch", description = "Side panel and long-press behaviour", position = 2)
	String touch = "touch";

	@Range(min = 200, max = 480)
	@ConfigItem(keyName = "panelWidth", name = "Panel width (dp)",
		description = "Width of the side panel. You can also drag the panel's left edge.", section = touch, position = 0)
	default int panelWidth() { return 256; }

	@ConfigItem(keyName = "panelOverlay", name = "Panel over the game",
		description = "Show the side panel on top of the game instead of shrinking the game next to it.", section = touch, position = 1)
	default boolean panelOverlay() { return false; }

	@Range(min = 40, max = 100)
	@ConfigItem(keyName = "panelOpacity", name = "Panel opacity (%)",
		description = "How solid the panel is when it is shown over the game.", section = touch, position = 2)
	default int panelOpacity() { return 85; }

	@Range(min = 0, max = 1500)
	@ConfigItem(keyName = "longPressMs", name = "Long-press time (ms)",
		description = "How long to hold for a right-click. 0 uses the Android setting.", section = touch, position = 3)
	default int longPressMs() { return 0; }

	@ConfigItem(keyName = "longPressVibrate", name = "Vibrate on right-click",
		description = "Short vibration when a long press opens the right-click menu.", section = touch, position = 4)
	default boolean longPressVibrate() { return true; }

	@ConfigItem(keyName = "navHidden", name = "Hide icon bar",
		description = "Hide the plugin icon bar. A small tab stays at the right edge; tap it to show the bar again.", section = touch, position = 5)
	default boolean navHidden() { return false; }

	@ConfigItem(keyName = "navTransparent", name = "Transparent icon bar",
		description = "Draw the plugin icon bar over the game with a see-through background, so the game keeps its full width.", section = touch, position = 6)
	default boolean navTransparent() { return false; }

	@Range(min = 0, max = 100)
	@ConfigItem(keyName = "navOpacity", name = "Icon bar opacity (%)",
		description = "How solid the icon bar's background is when it is transparent. The icons stay fully visible.", section = touch, position = 7)
	default int navOpacity() { return 40; }

	@ConfigItem(keyName = "navOrder", name = "Icon order", description = "Order of the plugin icons, set by long-press dragging", hidden = true)
	default String navOrder() { return ""; }

	@ConfigSection(name = "117 HD", description = "Automatic 117 HD quality", position = 3)
	String hd = "hd";

	@ConfigItem(keyName = "hdAutoQuality", name = "Auto quality",
		description = "While 117 HD is on, adjust its resolution, anti-aliasing, shadows and lights to hold the target FPS. Draw distance stays as you set it.",
		section = hd, position = 0)
	default boolean hdAutoQuality() { return true; }

	@Range(min = 15, max = 120)
	@ConfigItem(keyName = "hdTargetFps", name = "Target FPS",
		description = "Frame rate auto quality aims for.", section = hd, position = 1)
	default int hdTargetFps() { return 30; }

	@ConfigSection(name = "Pinned keys", description = "Keys shown on the mobile toolbar", position = 3)
	String pinnedKeys = "pinnedKeys";

	@ConfigItem(keyName = "pinKeysAtBottom", name = "Pin keys at bottom",
		description = "Place pinned keys below the plugin icons instead of above them.", section = pinnedKeys, position = 0)
	default boolean pinKeysAtBottom() { return false; }

	@ConfigItem(keyName = "pinControl", name = "Pin Control",
		description = "Show Control on the toolbar.", section = pinnedKeys, position = 1)
	default boolean pinControl() { return false; }

	@ConfigItem(keyName = "pinShift", name = "Pin Shift",
		description = "Show Shift on the toolbar.", section = pinnedKeys, position = 2)
	default boolean pinShift() { return true; }

	@ConfigItem(keyName = "pinAlt", name = "Pin Alt",
		description = "Show Alt on the toolbar.", section = pinnedKeys, position = 3)
	default boolean pinAlt() { return true; }

	@ConfigItem(keyName = "pinSpace", name = "Pin Space",
		description = "Show Space on the toolbar.", section = pinnedKeys, position = 4)
	default boolean pinSpace() { return false; }

	@ConfigItem(keyName = "pin0", name = "Pin 0",
		description = "Show 0 on the toolbar.", section = pinnedKeys, position = 5)
	default boolean pin0() { return false; }

	@ConfigItem(keyName = "pin1", name = "Pin 1",
		description = "Show 1 on the toolbar.", section = pinnedKeys, position = 6)
	default boolean pin1() { return false; }

	@ConfigItem(keyName = "pin2", name = "Pin 2",
		description = "Show 2 on the toolbar.", section = pinnedKeys, position = 7)
	default boolean pin2() { return false; }

	@ConfigItem(keyName = "pin3", name = "Pin 3",
		description = "Show 3 on the toolbar.", section = pinnedKeys, position = 8)
	default boolean pin3() { return false; }

	@ConfigItem(keyName = "pin4", name = "Pin 4",
		description = "Show 4 on the toolbar.", section = pinnedKeys, position = 9)
	default boolean pin4() { return false; }

	@ConfigItem(keyName = "pin5", name = "Pin 5",
		description = "Show 5 on the toolbar.", section = pinnedKeys, position = 10)
	default boolean pin5() { return false; }

	@ConfigItem(keyName = "pin6", name = "Pin 6",
		description = "Show 6 on the toolbar.", section = pinnedKeys, position = 11)
	default boolean pin6() { return false; }

	@ConfigItem(keyName = "pin7", name = "Pin 7",
		description = "Show 7 on the toolbar.", section = pinnedKeys, position = 12)
	default boolean pin7() { return false; }

	@ConfigItem(keyName = "pin8", name = "Pin 8",
		description = "Show 8 on the toolbar.", section = pinnedKeys, position = 13)
	default boolean pin8() { return false; }

	@ConfigItem(keyName = "pin9", name = "Pin 9",
		description = "Show 9 on the toolbar.", section = pinnedKeys, position = 14)
	default boolean pin9() { return false; }

	@ConfigItem(keyName = "pinUp", name = "Pin Up arrow",
		description = "Show the Up arrow on the toolbar.", section = pinnedKeys, position = 15)
	default boolean pinUp() { return false; }

	@ConfigItem(keyName = "pinDown", name = "Pin Down arrow",
		description = "Show the Down arrow on the toolbar.", section = pinnedKeys, position = 16)
	default boolean pinDown() { return false; }

	@ConfigItem(keyName = "pinLeft", name = "Pin Left arrow",
		description = "Show the Left arrow on the toolbar.", section = pinnedKeys, position = 17)
	default boolean pinLeft() { return false; }

	@ConfigItem(keyName = "pinRight", name = "Pin Right arrow",
		description = "Show the Right arrow on the toolbar.", section = pinnedKeys, position = 18)
	default boolean pinRight() { return false; }

	@ConfigItem(keyName = "pinEnter", name = "Pin Enter",
		description = "Show Enter on the toolbar.", section = pinnedKeys, position = 19)
	default boolean pinEnter() { return false; }

	// No Lombok here: SwingPanelHost (Kotlin) reads getScale(), and Kotlin compiles
	// against these sources before Lombok has generated anything.
	enum SidebarScale
	{
		P100("100%", 1f),
		P90("90%", 0.9f),
		P80("80%", 0.8f),
		P70("70%", 0.7f),
		P60("60%", 0.6f);

		private final String label;
		private final float scale;

		SidebarScale(String label, float scale)
		{
			this.label = label;
			this.scale = scale;
		}

		public float getScale()
		{
			return scale;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(
		keyName = SIDEBAR_SCALE,
		name = "Sidebar scale",
		description = "Size of sidebar panels. Lower values draw panels smaller so more fits on screen.",
		position = 1
	)
	default SidebarScale sidebarScale()
	{
		return SidebarScale.P100;
	}
}
