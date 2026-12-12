package com.heavybonesack;

import com.google.inject.Provides;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.ItemDespawned;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Text;

/**
 * The game does not send the bonesack's contents on its own (only after "Check > Count bones"),
 * so the count is tracked from what the player does:
 *  - Count bones message           -> exact count
 *  - Fill / use bone on sack       -> + number of bones that left the inventory
 *  - Take bones with sack open     -> +1 per bone that vanishes next to the player (taken back if it
 *                                    shows up in the inventory instead)
 *  - Empty in bank                 -> 0
 *  - Check > Empty (inventory)     -> - number of bones that arrived in the inventory
 * Doing "Count bones" now and then corrects any drift.
 */
@Slf4j
@PluginDescriptor(
	name = "Heavy Bonesack",
	description = "Shows how many bones are in the heavy bonesack and makes Empty the left-click in the bank when it has bones",
	tags = {"bones", "bonesack", "prayer", "rag and bone", "count", "bank", "swap"}
)
public class HeavyBonesackPlugin extends Plugin
{
	static final int CAPACITY = 28;
	private static final String COUNT_KEY = "boneCount";
	private static final Pattern NUMBER = Pattern.compile("(\\d+)");

	private static final int FILL_EMPTY_TIMEOUT = 5;  // ticks
	private static final int TAKE_TIMEOUT = 30;       // ticks (player may have to walk to the bone)
	private static final int PICKUP_CONFIRM_TICKS = 2; // ticks to wait for a possible inventory gain

	private enum Pending
	{
		NONE, FILL, EMPTY_TO_INVENTORY
	}

	@Inject
	private Client client;

	@Inject
	private HeavyBonesackConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private HeavyBonesackOverlay overlay;

	/** -1 = unknown */
	@Getter
	private int boneCount = -1;

	private int inventoryBones = -1;

	private Pending pending = Pending.NONE;
	private int pendingTick;

	// "Take" tracking: last tick of the pickup window, and ticks of +1s not yet confirmed
	private int takeWindowUntil = -1;
	private final Deque<Integer> recentPickups = new ArrayDeque<>();

	@Provides
	HeavyBonesackConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(HeavyBonesackConfig.class);
	}

	static boolean isHeavyBonesack(int itemId)
	{
		return itemId == ItemID.HEAVY_BONESACK || itemId == ItemID.HEAVY_BONESACK_OPEN;
	}

	@Override
	protected void startUp()
	{
		overlayManager.add(overlay);
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			onLogin();
		}
	}

	@Override
	protected void shutDown()
	{
		overlayManager.remove(overlay);
		boneCount = -1;
		inventoryBones = -1;
		clearPending();
		clearTake();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			onLogin();
		}
	}

	private void onLogin()
	{
		Integer saved = configManager.getRSProfileConfiguration(HeavyBonesackConfig.GROUP, COUNT_KEY, Integer.class);
		boneCount = saved != null ? saved : -1;

		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		inventoryBones = inv != null ? countBones(inv) : -1;

		ItemContainer sack = client.getItemContainer(InventoryID.BONESACK_INV);
		if (sack != null)
		{
			setCount(countAll(sack));
		}
	}

	// --- Helpers ------------------------------------------------------------

	private boolean isBone(int itemId)
	{
		if (itemId <= 0 || isHeavyBonesack(itemId))
		{
			return false;
		}
		ItemComposition def = client.getItemDefinition(itemId);
		// noted bones can't go in the sack
		return def.getNote() == -1 && def.getName().toLowerCase().endsWith("bones");
	}

	private int countBones(ItemContainer container)
	{
		int total = 0;
		for (Item item : container.getItems())
		{
			if (isBone(item.getId()))
			{
				total += Math.max(1, item.getQuantity());
			}
		}
		return total;
	}

	private static int countAll(ItemContainer container)
	{
		int total = 0;
		for (Item item : container.getItems())
		{
			if (item.getId() > 0)
			{
				total += Math.max(1, item.getQuantity());
			}
		}
		return total;
	}

	private boolean sackOpenInInventory()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		return inv != null && inv.contains(ItemID.HEAVY_BONESACK_OPEN);
	}

	private void setCount(int count)
	{
		count = Math.max(-1, Math.min(CAPACITY, count));
		if (count == boneCount)
		{
			return;
		}
		boneCount = count;
		configManager.setRSProfileConfiguration(HeavyBonesackConfig.GROUP, COUNT_KEY, count);
	}

	private void addToCount(int delta)
	{
		if (boneCount >= 0)
		{
			setCount(Math.max(0, boneCount + delta));
		}
	}

	private void clearPending()
	{
		pending = Pending.NONE;
	}

	private void clearTake()
	{
		takeWindowUntil = -1;
		recentPickups.clear();
	}

	private void purgeOldPickups(int tick)
	{
		while (!recentPickups.isEmpty() && tick - recentPickups.peekFirst() > PICKUP_CONFIRM_TICKS)
		{
			recentPickups.pollFirst();
		}
	}

	// --- What the player clicked ----------------------------------------------

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		final String option = Text.removeTags(event.getMenuOption()).toLowerCase();
		final String target = Text.removeTags(event.getMenuTarget()).toLowerCase();
		final int tick = client.getTickCount();

		// Fill, or using a bone on the sack ("Use Bones -> Heavy bonesack")
		if ((option.equals("fill") && isHeavyBonesack(event.getItemId()))
			|| (option.equals("use") && target.contains("->") && target.contains("bonesack")))
		{
			pending = Pending.FILL;
			pendingTick = tick;
			return;
		}

		// Empty
		// "Empty" in the inventory, "Empty-to-bank" in the bank (since the Dec 2026 menu change)
		if (option.startsWith("empty") && isHeavyBonesack(event.getItemId()))
		{
			if (WidgetUtil.componentToInterface(event.getParam1()) == InterfaceID.BANKSIDE)
			{
				// Bank: everything goes straight into the bank
				setCount(0);
				clearPending();
			}
			else
			{
				// Check > Empty near a bank: bones come into the inventory
				pending = Pending.EMPTY_TO_INVENTORY;
				pendingTick = tick;
			}
			return;
		}

		// Picking a bone up off the ground while the sack is open
		if (option.equals("take") && isGroundItemAction(event.getMenuAction()) && isBone(event.getId())
			&& sackOpenInInventory())
		{
			// Every Take click extends the window, so fast multi-pickups all count
			takeWindowUntil = tick + TAKE_TIMEOUT;
		}
	}

	private static boolean isGroundItemAction(MenuAction action)
	{
		switch (action)
		{
			case GROUND_ITEM_FIRST_OPTION:
			case GROUND_ITEM_SECOND_OPTION:
			case GROUND_ITEM_THIRD_OPTION:
			case GROUND_ITEM_FOURTH_OPTION:
			case GROUND_ITEM_FIFTH_OPTION:
				return true;
			default:
				return false;
		}
	}

	// --- What actually happened ---------------------------------------------

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() == InventoryID.BONESACK_INV)
		{
			setCount(countAll(event.getItemContainer()));
			return;
		}

		if (event.getContainerId() != InventoryID.INV)
		{
			return;
		}

		final int now = countBones(event.getItemContainer());
		final int before = inventoryBones;
		inventoryBones = now;
		if (before < 0)
		{
			return;
		}

		final int delta = now - before;
		final int tick = client.getTickCount();

		if (pending != Pending.NONE && tick - pendingTick <= FILL_EMPTY_TIMEOUT)
		{
			if (pending == Pending.FILL && delta < 0)
			{
				addToCount(-delta);
				clearPending();
			}
			else if (pending == Pending.EMPTY_TO_INVENTORY && delta > 0)
			{
				addToCount(-delta);
				clearPending();
			}
		}

		if (delta > 0 && pending != Pending.EMPTY_TO_INVENTORY && !recentPickups.isEmpty())
		{
			// Some picked-up bones went into the inventory instead of the sack: undo those +1s
			purgeOldPickups(tick);
			int undo = Math.min(delta, recentPickups.size());
			for (int i = 0; i < undo; i++)
			{
				recentPickups.pollLast();
			}
			addToCount(-undo);
		}
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned event)
	{
		final int tick = client.getTickCount();
		if (tick > takeWindowUntil || boneCount < 0 || boneCount >= CAPACITY
			|| !isBone(event.getItem().getId()) || !sackOpenInInventory())
		{
			return;
		}

		Player player = client.getLocalPlayer();
		if (player == null)
		{
			return;
		}

		WorldPoint itemLoc = event.getTile().getWorldLocation();
		if (itemLoc.distanceTo(player.getWorldLocation()) <= 1)
		{
			// Count it right away; undone in onItemContainerChanged if it lands in the inventory
			int qty = Math.max(1, event.getItem().getQuantity());
			for (int i = 0; i < qty; i++)
			{
				recentPickups.addLast(tick);
			}
			addToCount(qty);
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		final int tick = client.getTickCount();

		if (pending != Pending.NONE && tick - pendingTick > FILL_EMPTY_TIMEOUT)
		{
			clearPending();
		}

		purgeOldPickups(tick);
		if (takeWindowUntil != -1 && tick > takeWindowUntil)
		{
			takeWindowUntil = -1;
		}
	}

	// --- "Check > Count bones" message ----------------------------------------

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() != ChatMessageType.GAMEMESSAGE && event.getType() != ChatMessageType.SPAM)
		{
			return;
		}

		final String msg = Text.removeTags(event.getMessage()).toLowerCase();
		if (!msg.contains("bonesack"))
		{
			return;
		}

		// "You can only empty your bonesack if you are near a bank." -> nothing happened
		if (msg.contains("can only") || msg.contains("near a bank"))
		{
			clearPending();
			return;
		}

		if (msg.contains("empty"))
		{
			setCount(0);
			return;
		}

		// Only trust numbers from "contains X" style messages, not "you add X bones" etc.
		if (!msg.contains("contain"))
		{
			return;
		}

		Matcher m = NUMBER.matcher(msg);
		if (m.find())
		{
			int n = Integer.parseInt(m.group(1));
			if (n >= 0 && n <= CAPACITY)
			{
				setCount(n);
			}
		}
	}

	// --- Bank left-click swap -----------------------------------------------

	@Subscribe
	public void onPostMenuSort(PostMenuSort event)
	{
		// The menu isn't rebuilt while open; swapping then would swap repeatedly
		if (!config.swapEmptyInBank() || client.isMenuOpen() || boneCount < 0)
		{
			return;
		}

		Menu menu = client.getMenu();
		MenuEntry[] entries = menu.getMenuEntries();

		int emptyIdx = -1;
		int depositIdx = -1;
		for (int i = 0; i < entries.length; i++)
		{
			MenuEntry entry = entries[i];
			if (!isHeavyBonesack(entry.getItemId())
				|| WidgetUtil.componentToInterface(entry.getParam1()) != InterfaceID.BANKSIDE)
			{
				continue;
			}

			String option = Text.removeTags(entry.getOption()).toLowerCase();
			if (option.startsWith("empty"))
			{
				emptyIdx = i;
			}
			// Op 2 is the bank's current default quantity (Deposit-1/5/10/X/All)
			else if (option.startsWith("deposit-") && (depositIdx == -1 || entry.getIdentifier() == 2))
			{
				depositIdx = i;
			}
		}

		// Bones in the sack -> Empty; empty sack -> the normal deposit option
		int wanted = boneCount > 0 ? emptyIdx : depositIdx;
		if (wanted == -1 || wanted == entries.length - 1)
		{
			return;
		}

		// Move it to the top (last = left-click), keeping the order of the rest
		MenuEntry entry = entries[wanted];
		if (entry.getType() == MenuAction.CC_OP_LOW_PRIORITY)
		{
			entry.setType(MenuAction.CC_OP);
		}
		System.arraycopy(entries, wanted + 1, entries, wanted, entries.length - 1 - wanted);
		entries[entries.length - 1] = entry;
		menu.setMenuEntries(entries);
	}
}
