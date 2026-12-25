package net.runelite.client.plugins.inferno;

import java.awt.Color;
import net.runelite.client.config.Alpha;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.FontType;
import net.runelite.client.config.Range;

@ConfigGroup("jinferno")
public interface InfernoConfig extends Config
{
	@ConfigSection(
		name = "Tick counters",
		description = "Attack counters over the Inferno's monsters",
		position = 0
	)
	String countersSection = "countersSection";

	@ConfigSection(
		name = "Appearance",
		description = "How the counters are drawn",
		position = 1
	)
	String appearanceSection = "appearanceSection";

	@ConfigItem(
		keyName = "tickCounters",
		name = "Tick counters",
		description = "Count down to each monster's next attack after it attacks",
		position = 0,
		section = countersSection
	)
	default boolean tickCounters()
	{
		return true;
	}

	@ConfigItem(
		keyName = "meleerDigTimer",
		name = "Meleer dig timer",
		description = "Small count under each meleer to its dig: orange for its first (50 ticks after the wave "
			+ "starts), yellow for the earliest it can dig after a reset (40 of 40-60 ticks), which happens when it "
			+ "hits you after the wave's first 30 ticks or comes back up from a dig",
		position = 2,
		section = countersSection
	)
	default boolean meleerDigTimer()
	{
		return true;
	}

	@ConfigItem(
		keyName = "healerHighlight",
		name = "Jad and Zuk healers",
		description = "Highlight the tile of Yt-HurKot (Jad) and Jal-MejJak (Zuk) red while healing, green once they've been tagged "
			+ "(attacking you)",
		position = 3,
		section = countersSection
	)
	default boolean healerHighlight()
	{
		return true;
	}

	@ConfigItem(
		keyName = "monsterHp",
		name = "Monster hp",
		description = "A small hp over bats, big blobs, meleers, rangers, magers, Jads and Zuk, like "
			+ "\"HP: 180/220 (82%)\", in green. Red within 5% above Zuk's Jad (480) and his enrage and healers (240), "
			+ "and a Jad's healers (175), and at 45 or less for meleers, rangers and magers",
		position = 4,
		section = countersSection
	)
	default boolean monsterHp()
	{
		return true;
	}

	@ConfigItem(
		keyName = "waveTimer",
		name = "Next wave timer",
		description = "A box above the chat box counting the ticks from \"Wave completed!\" to the next wave "
			+ "spawning (7 down to 1 on the spawn tick), except going into Zuk",
		position = 5,
		section = countersSection
	)
	default boolean waveTimer()
	{
		return true;
	}

	@ConfigItem(
		keyName = "hotkeyReminder",
		name = "Hotkey reminder",
		description = "In the Inferno, a box above the chat box with the icon of what the AHK's 5, 6, t and 7 hotkeys "
			+ "switch you to (crossed out if pressing it now would click nothing); each lights up when its click lands",
		position = 6,
		section = countersSection
	)
	default boolean hotkeyReminder()
	{
		return true;
	}

	@ConfigItem(
		keyName = "hotkeyMarkers",
		name = "AHK hotkey markers",
		description = "In the Inferno and the city outside it, small squares in the corners of the inventory slots the AHK's 5, 6, t and 7 "
			+ "hotkeys should click (t top-left, 6 top-right, 5 bottom-left, 7 bottom-right; coloured by item), "
			+ "which the script reads",
		position = 7,
		section = countersSection
	)
	default boolean hotkeyMarkers()
	{
		return true;
	}

	@Alpha
	@ConfigItem(
		keyName = "magicColor",
		name = "Magic",
		description = "Counter color after a magic attack",
		position = 0,
		section = appearanceSection
	)
	default Color magicColor()
	{
		return Color.CYAN;
	}

	@Alpha
	@ConfigItem(
		keyName = "rangedColor",
		name = "Ranged",
		description = "Counter color after a ranged attack",
		position = 1,
		section = appearanceSection
	)
	default Color rangedColor()
	{
		return Color.GREEN;
	}

	@Alpha
	@ConfigItem(
		keyName = "meleeColor",
		name = "Melee",
		description = "Counter color after a melee attack",
		position = 2,
		section = appearanceSection
	)
	default Color meleeColor()
	{
		return Color.RED;
	}

	@ConfigItem(
		keyName = "font",
		name = "Font",
		description = "Font for the counters",
		position = 3,
		section = appearanceSection
	)
	default FontType font()
	{
		return FontType.BOLD.withSize(30);
	}

	@Range(min = 0, max = 300)
	@ConfigItem(
		keyName = "textZ",
		name = "Text height",
		description = "How high above the monster the counter is drawn",
		position = 4,
		section = appearanceSection
	)
	default int textZ()
	{
		return 50;
	}
}
