package com.heavybonesack;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class HeavyBonesackPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(HeavyBonesackPlugin.class);
		RuneLite.main(args);
	}
}
