package net.runelite.client.plugins.inferno;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.client.game.ItemManager;

/**
 * Like the Instant Inventory plugin: when you click Wield/Wear/Equip on an inventory item, it's treated as done
 * straight away, before the game confirms it on the next tick:
 * - a weapon or amulet counts as worn now (the hotkey reminder and markers switch the moment you click)
 * - the slot you clicked is "in use" until the game updates it, since what's shown there is out of date and
 *   clicking it again wouldn't work
 */
class GearPrediction
{
	static final Set<String> EQUIP_OPTIONS = Set.of("Wear", "Wield", "Equip");
	// Worn equipment and the inventory
	private static final int EQUIPMENT = 94;
	private static final int INVENTORY = 93;
	// A click the game never confirmed (e.g. it failed) stops counting after this many ticks
	private static final int MAX_TICKS = 2;

	/** A click the game hasn't handled yet. */
	private static final class Pending
	{
		final int itemId;
		final int invSlot;
		// Equipment slot it goes in, if it's a weapon or amulet we follow; else -1
		final int equipSlot;
		final int tick;

		Pending(int itemId, int invSlot, int equipSlot, int tick)
		{
			this.itemId = itemId;
			this.invSlot = invSlot;
			this.equipSlot = equipSlot;
			this.tick = tick;
		}
	}

	private final Client client;
	private final ItemManager itemManager;
	private final List<Pending> pending = new ArrayList<>();

	GearPrediction(Client client, ItemManager itemManager)
	{
		this.client = client;
		this.itemManager = itemManager;
	}

	/** A menu click on an inventory item: if it equips something, remember it until the game catches up. */
	void onEquipClick(String option, int itemId, int invSlot)
	{
		if (option == null || !EQUIP_OPTIONS.contains(option) || itemId <= 0)
		{
			return;
		}
		predict(itemId, invSlot);
	}

	/** Counts this inventory item as going on now (a click on it is made or on its way). */
	void predict(int itemId, int invSlot)
	{
		String name = itemManager.getItemComposition(itemId).getName().toLowerCase();
		pending.add(new Pending(itemId, invSlot, equipSlotOf(name), client.getTickCount()));
	}

	/**
	 * Your equipment or inventory changed: a click is handled once its item has left the inventory slot (the
	 * game put it on, and whatever it replaced, if anything, took its place). Not all clicks made so far: a
	 * hotkey's clicks can straddle two ticks, and the ones counted ahead (see HotkeyPlan) may not have been
	 * handled yet. A click the game never handles (e.g. it failed) drops out after MAX_TICKS.
	 */
	void onContainerChanged()
	{
		int now = client.getTickCount();
		ItemContainer inventory = client.getItemContainer(INVENTORY);
		pending.removeIf(p -> now - p.tick > MAX_TICKS || inventory == null || !holds(inventory, p.invSlot, p.itemId));
	}

	private static boolean holds(ItemContainer inventory, int slot, int itemId)
	{
		Item item = slot < 0 ? null : inventory.getItem(slot);
		return item != null && item.getId() == itemId;
	}

	/** The item in this equipment slot, counting clicks the game hasn't confirmed yet; -1 if empty. */
	int worn(EquipmentInventorySlot slot)
	{
		int now = client.getTickCount();
		// The game handles clicks in order, so the last one wins
		for (int i = pending.size() - 1; i >= 0; i--)
		{
			Pending p = pending.get(i);
			if (p.equipSlot == slot.getSlotIdx() && now - p.tick <= MAX_TICKS)
			{
				return p.itemId;
			}
		}
		ItemContainer equipment = client.getItemContainer(EQUIPMENT);
		Item item = equipment == null ? null : equipment.getItem(slot.getSlotIdx());
		return item == null || item.getId() <= 0 ? -1 : item.getId();
	}

	/** The item the game says is in this equipment slot, ignoring clicks not confirmed yet; -1 if empty. */
	int confirmedWorn(EquipmentInventorySlot slot)
	{
		ItemContainer equipment = client.getItemContainer(EQUIPMENT);
		Item item = equipment == null ? null : equipment.getItem(slot.getSlotIdx());
		return item == null || item.getId() <= 0 ? -1 : item.getId();
	}

	/** Inventory slots clicked to equip that the game hasn't updated yet. */
	Set<Integer> pendingSlots()
	{
		int now = client.getTickCount();
		Set<Integer> slots = new HashSet<>();
		for (Pending p : pending)
		{
			if (now - p.tick <= MAX_TICKS && p.invSlot >= 0)
			{
				slots.add(p.invSlot);
			}
		}
		return slots;
	}

	private static int equipSlotOf(String name)
	{
		if (HotkeyPlan.isWeapon(name))
		{
			return EquipmentInventorySlot.WEAPON.getSlotIdx();
		}
		if (name.startsWith("necklace of rupture") || name.startsWith("amulet of blood fury"))
		{
			return EquipmentInventorySlot.AMULET.getSlotIdx();
		}
		if (name.startsWith(HotkeyPlan.RANGED_BODY) || name.startsWith(HotkeyPlan.MELEE_BODY))
		{
			return EquipmentInventorySlot.BODY.getSlotIdx();
		}
		if (name.startsWith(HotkeyPlan.RANGED_LEGS) || name.startsWith(HotkeyPlan.MELEE_LEGS))
		{
			return EquipmentInventorySlot.LEGS.getSlotIdx();
		}
		return -1;
	}
}
