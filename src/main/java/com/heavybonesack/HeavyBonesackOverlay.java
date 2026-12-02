package com.heavybonesack;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;
import net.runelite.client.ui.overlay.components.TextComponent;

class HeavyBonesackOverlay extends WidgetItemOverlay
{
	private final HeavyBonesackPlugin plugin;
	private final HeavyBonesackConfig config;

	@Inject
	HeavyBonesackOverlay(HeavyBonesackPlugin plugin, HeavyBonesackConfig config)
	{
		this.plugin = plugin;
		this.config = config;
		showOnInventory();   // inventory, bank side inventory, deposit box, etc.
		showOnEquipment();   // equipment tab (it's a cape)
		showOnBank();        // while stored in the bank
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
	{
		if (!config.showCount() || !HeavyBonesackPlugin.isHeavyBonesack(itemId))
		{
			return;
		}

		final int count = plugin.getBoneCount();
		final String text = count < 0 ? "?" : String.valueOf(count);
		final Color color = count >= HeavyBonesackPlugin.CAPACITY ? config.fullColor() : config.countColor();

		graphics.setFont(FontManager.getRunescapeSmallFont());

		final Rectangle bounds = widgetItem.getCanvasBounds();
		final TextComponent textComponent = new TextComponent();
		textComponent.setPosition(new Point(bounds.x - 1, bounds.y + 15));
		textComponent.setText(text);
		textComponent.setColor(color);
		textComponent.render(graphics);
	}
}
