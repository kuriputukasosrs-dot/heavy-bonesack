package com.heavybonesack;

import java.awt.Color;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(HeavyBonesackConfig.GROUP)
public interface HeavyBonesackConfig extends Config
{
	String GROUP = "heavybonesack";

	@ConfigItem(
		keyName = "showCount",
		name = "Show bone count",
		description = "Show how many bones are in the heavy bonesack on top of the item",
		position = 1
	)
	default boolean showCount()
	{
		return true;
	}

	@ConfigItem(
		keyName = "countColor",
		name = "Count color",
		description = "Color of the bone count number",
		position = 2
	)
	default Color countColor()
	{
		return Color.WHITE;
	}

	@ConfigItem(
		keyName = "fullColor",
		name = "Full color",
		description = "Color of the bone count number when the sack is full (28)",
		position = 3
	)
	default Color fullColor()
	{
		return Color.RED;
	}

	@ConfigItem(
		keyName = "swapEmptyInBank",
		name = "Left-click Empty in bank",
		description = "When the sack has bones in it, make 'Empty' the left-click option in the bank."
			+ " When the sack is empty, the bank's normal deposit option is made left-click.",
		position = 4
	)
	default boolean swapEmptyInBank()
	{
		return true;
	}
}
