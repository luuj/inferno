package net.runelite.client.plugins.inferno;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.client.game.ItemManager;

/**
 * What the Inferno AHK's 5, 6 and t hotkeys should click right now, as inventory slots. Items can be anywhere
 * in the inventory. Goes by what you're wearing (counting clicks the game hasn't confirmed yet):
 * - t: the other weapon in your set. Ranged: chins or crossbows -> twisted bow, twisted bow -> crossbows.
 *   Melee: scythe -> dragon claws, claws -> scythe, Dinh's blazing bulwark -> scythe (claws if there's none).
 * - 6 (ranged only): chins -> crossbows; twisted bow or crossbows -> chins + twisted buckler.
 * - 5: switch set. Every piece of the other set in your inventory, and that set's weapon: the one in row 1
 *   slot 2, else the one you last used with it (twisted bow / scythe the first time), plus the buckler if
 *   that's the chins. The bulwark only counts while it's in row 1 slot 2; no other hotkey switches to it.
 * - 7: flick tank gear. Masori body on: the torva platebody and platelegs; torva platebody on: the Masori body
 *   and chaps.
 * Which set you're in comes from your amulet: necklace of rupture = ranged, amulet of blood fury = melee
 * (or your weapon, if it's neither).
 */
class HotkeyPlan
{
	static final String TBOW = "twisted bow";
	static final String ACB = "ascension crossbow";
	static final String CHINS = "black chinchompa";
	static final String CLAWS = "dragon claws";
	static final String SCYTHE = "scythe of vitur";
	static final String BUCKLER = "twisted buckler";
	static final String BULWARK = "dinh's blazing bulwark";
	// The chest pieces 7 flicks
	static final String RANGED_BODY = "masori body";
	static final String MELEE_BODY = "sanguine torva platebody";
	static final String RANGED_LEGS = "masori chaps";
	static final String MELEE_LEGS = "sanguine torva platelegs";

	private static final String[] RANGED_GEAR = {"masori body (f)", "masori chaps (f)", "zaryte vambraces",
		"dizana's max cape", "necklace of rupture"};
	private static final String[] MELEE_GEAR = {"sanguine torva platebody", "sanguine torva platelegs",
		"ferocious gloves", "infernal max cape", "amulet of blood fury"};

	private static final int INVENTORY = 93;
	// The hotkey items are only ever in the top 2 rows and the first 3 slots of row 3 (slots 0-10), and the
	// script only looks there
	private static final int SLOTS = 11;
	// Row 1 slot 2: where 5's weapon lives
	private static final int SWAP_SLOT = 1;

	/** Which set you have on. */
	enum Gear
	{
		RANGED, MELEE, UNKNOWN
	}

	private final Client client;
	private final ItemManager itemManager;
	private final GearPrediction prediction;

	// The weapon you last used in each set, for 5 to switch back to
	private String lastRanged = TBOW;
	private String lastMelee = SCYTHE;

	// Results of the last update()
	// When a click last landed on an item marked for each hotkey ("5", "6", "t", "7"), in ms
	private final Map<String, Long> landed = new HashMap<>();

	/** The hotkey of the last swap, and its items the game took no click for (e.g. it came too soon): click again. */
	String swapKey;
	final List<Integer> missed = new ArrayList<>();
	// The last swap's items with no click taken yet (slot -> item), the last slot taken, and when
	private final Map<Integer, Integer> notTaken = new HashMap<>();
	private int lastTaken;
	private long takenAt;
	// A 5 swap's clicks all come within this long of each other
	private static final long BURST_MS = 500;
	// The last item of a swap counts as missed this long after the one before it went on: the script's clicks are at
	// most 100 ms apart, and the game takes up to 60 to handle one
	private static final long MISSED_MS = 170;
	// Missed items stay marked this long
	private static final long MISSED_FOR_MS = 1000;

	final List<Integer> t = new ArrayList<>();
	final List<Integer> six = new ArrayList<>();
	final List<Integer> five = new ArrayList<>();
	// 7: the other chest piece and legs (tank gear flick)
	final List<Integer> seven = new ArrayList<>();
	// Lower-case names of the clickable inventory items, by slot (null = empty or not clickable yet)
	private final String[] names = new String[SLOTS];
	private final int[] ids = new int[SLOTS];
	// When your chest piece doesn't match your amulet's set: the item id of the matching one in your inventory
	// (what 7 puts back on), -1 if it isn't there; 0 when they match
	int sevenItem;
	// The worn weapon kind (TBOW, ACB, ...), or null
	String weapon;
	// The weapon 5 puts on, or null
	String fiveWeapon;
	Gear worn = Gear.UNKNOWN;

	HotkeyPlan(Client client, ItemManager itemManager, GearPrediction prediction)
	{
		this.client = client;
		this.itemManager = itemManager;
		this.prediction = prediction;
	}

	/** Works out every hotkey's clicks; cheap enough to run every frame. */
	void update()
	{
		t.clear();
		six.clear();
		five.clear();
		seven.clear();
		fiveWeapon = null;
		java.util.Arrays.fill(names, null);
		java.util.Arrays.fill(ids, 0);
		sevenItem = 0;

		java.util.Set<Integer> pending = prediction.pendingSlots();
		ItemContainer inv = client.getItemContainer(INVENTORY);
		updateMissed(inv);
		if (inv != null)
		{
			Item[] items = inv.getItems();
			for (int slot = 0; slot < Math.min(items.length, names.length); slot++)
			{
				Item item = items[slot];
				// A slot just clicked shows an item that's about to leave: not clickable until the game updates
				if (item != null && item.getId() > 0 && !pending.contains(slot))
				{
					names[slot] = itemManager.getItemComposition(item.getId()).getName().toLowerCase();
					ids[slot] = item.getId();
				}
			}
		}

		weapon = kindOf(name(prediction.worn(EquipmentInventorySlot.WEAPON)));
		String amulet = name(prediction.worn(EquipmentInventorySlot.AMULET));
		if (amulet != null && amulet.startsWith("necklace of rupture"))
		{
			worn = Gear.RANGED;
		}
		else if (amulet != null && amulet.startsWith("amulet of blood fury"))
		{
			worn = Gear.MELEE;
		}
		else
		{
			worn = isRanged(weapon) ? Gear.RANGED : isMelee(weapon) ? Gear.MELEE : Gear.UNKNOWN;
		}

		if (isRanged(weapon))
		{
			lastRanged = weapon;
		}
		else if (isMelee(weapon) && !weapon.equals(BULWARK))
		{
			lastMelee = weapon;
		}

		// 7: chest piece doesn't match the amulet (e.g. torva platebody on with the necklace of rupture)
		String body = name(prediction.worn(EquipmentInventorySlot.BODY));
		String wantBody = null;
		if (body != null && worn == Gear.RANGED && body.startsWith(MELEE_BODY))
		{
			wantBody = RANGED_BODY;
		}
		else if (body != null && worn == Gear.MELEE && body.startsWith(RANGED_BODY))
		{
			wantBody = MELEE_BODY;
		}
		if (wantBody != null)
		{
			int slot = find(wantBody);
			if (slot >= 0)
			{
				sevenItem = ids[slot];
			}
			else
			{
				// Mid-flick it's still on you as far as the game has confirmed: it'll be back in a moment
				int confirmed = prediction.confirmedWorn(EquipmentInventorySlot.BODY);
				String confirmedName = name(confirmed);
				sevenItem = confirmedName != null && confirmedName.startsWith(wantBody) ? confirmed : -1;
			}
		}

		// t
		String tTarget = tTarget();
		if (tTarget != null)
		{
			add(t, tTarget);
		}

		// 6
		for (String target : sixTargets())
		{
			add(six, target);
		}

		// 5
		if (worn == Gear.RANGED)
		{
			for (String gear : MELEE_GEAR)
			{
				add(five, gear);
			}
			fiveWeapon = bulwarkInSwapSlot() ? BULWARK : setWeapon(lastMelee, SCYTHE, CLAWS);
			fiveWeapon = orMissing(fiveWeapon, lastMelee);
			addWeapon(five, fiveWeapon);
		}
		else if (worn == Gear.MELEE)
		{
			for (String gear : RANGED_GEAR)
			{
				add(five, gear);
			}
			fiveWeapon = setWeapon(lastRanged, TBOW, ACB, CHINS);
			fiveWeapon = orMissing(fiveWeapon, lastRanged);
			if (fiveWeapon != null)
			{
				addWeapon(five, fiveWeapon);
				if (fiveWeapon.equals(CHINS))
				{
					add(five, BUCKLER);
				}
			}
		}
		// 7: swap chest and legs to the other kind: Masori on -> torva body and legs, torva on -> Masori
		if (body != null && body.startsWith(RANGED_BODY))
		{
			add(seven, MELEE_BODY);
			add(seven, MELEE_LEGS);
		}
		else if (body != null && body.startsWith(MELEE_BODY))
		{
			add(seven, RANGED_BODY);
			add(seven, RANGED_LEGS);
		}
		seven.sort(null);
		five.sort(null);
		six.sort(null);
	}

	/**
	 * The weapon 5 puts on: whichever of that set's weapons is in row 1 slot 2 (so swapping a different one in
	 * there moves the marker to it); else the one you last used with that set, else the first of the others you
	 * have (the last one even while it's still on you mid-swap: the game hasn't moved it to your inventory
	 * yet).
	 */
	private String setWeapon(String last, String... others)
	{
		String inSwapSlot = kindAt(SWAP_SLOT);
		if (inSwapSlot != null && (inSwapSlot.equals(last) || java.util.Arrays.asList(others).contains(inSwapSlot)))
		{
			return inSwapSlot;
		}
		if (has(last))
		{
			return last;
		}
		if (comingBack(last))
		{
			// Still on you while the swap goes through: it'll be back in your inventory in a moment
			return last;
		}
		for (String w : others)
		{
			if (has(w))
			{
				return w;
			}
		}
		return null;
	}

	/** Whether the bulwark is in row 1 slot 2, or on its way there (a swap off it is going through). */
	private boolean bulwarkInSwapSlot()
	{
		return BULWARK.equals(kindAt(SWAP_SLOT))
			|| comingBack(BULWARK) && prediction.pendingSlots().contains(SWAP_SLOT);
	}

	/**
	 * 5's weapon, or if none of that set's weapons is in your inventory, the one it would have been, so the
	 * reminder still shows which weapon 5 is for.
	 */
	private String orMissing(String found, String last)
	{
		return found != null ? found : last;
	}

	/** Whether this weapon is on you as far as the game has confirmed, but a swap off it is going through. */
	private boolean comingBack(String kind)
	{
		return kind != null && kind.equals(kindOf(name(prediction.confirmedWorn(EquipmentInventorySlot.WEAPON))))
			&& !kind.equals(weapon);
	}

	/**
	 * Whether pressing this hotkey ("5", "6", "t", "7") now would click nothing. Not while a swap is still
	 * going through: what it needs may be what you just took off, which the game hasn't put back in your
	 * inventory yet.
	 */
	boolean doesNothing(String key)
	{
		return slotsOf(key).isEmpty() && prediction.pendingSlots().isEmpty();
	}

	/** Marks 5's weapon: row 1 slot 2 if that's where it is, else wherever it is. */
	private void addWeapon(List<Integer> slots, String kind)
	{
		if (kind != null && kind.equals(kindAt(SWAP_SLOT)))
		{
			if (!slots.contains(SWAP_SLOT))
			{
				slots.add(SWAP_SLOT);
			}
		}
		else
		{
			add(slots, kind);
		}
	}

	/** The weapon t switches to, or null. */
	String tTarget()
	{
		if (weapon == null)
		{
			return null;
		}
		switch (weapon)
		{
			case CHINS:
			case ACB:
				return TBOW;
			case TBOW:
				return ACB;
			case SCYTHE:
				return CLAWS;
			case CLAWS:
				return SCYTHE;
			case BULWARK:
				return has(CLAWS) && !has(SCYTHE) && !comingBack(SCYTHE) ? CLAWS : SCYTHE;
			default:
				return null;
		}
	}

	/** What 6 switches to (ranged only). */
	List<String> sixTargets()
	{
		List<String> targets = new ArrayList<>();
		if (CHINS.equals(weapon))
		{
			targets.add(ACB);
		}
		else if (TBOW.equals(weapon) || ACB.equals(weapon))
		{
			targets.add(CHINS);
			targets.add(BUCKLER);
		}
		return targets;
	}

	/** Whether this item (kind or name start) is in your inventory and clickable now. */
	boolean has(String kind)
	{
		return find(kind) >= 0;
	}

	private void add(List<Integer> slots, String kind)
	{
		int slot = find(kind);
		if (slot >= 0 && !slots.contains(slot))
		{
			slots.add(slot);
		}
	}

	/**
	 * The game registered a click on this inventory slot: if it's an item marked for a hotkey, note that hotkey's
	 * click landed (the reminder lights it up). Uses the markers as they were when the click was made. The body
	 * and legs can be marked for both 5 and 7: during a 5 swap (5's weapon or amulet clicked just before) it's 5,
	 * otherwise 7.
	 */
	void onEquipClick(String option, int slot)
	{
		if (option == null || !GearPrediction.EQUIP_OPTIONS.contains(option) || slot < 0)
		{
			return;
		}
		long now = System.currentTimeMillis();
		if (notTaken.remove(slot) != null)
		{
			lastTaken = Math.max(lastTaken, slot);
			takenAt = now;
		}
		boolean inFive = five.contains(slot), inSeven = seven.contains(slot);
		String key = null;
		if (t.contains(slot))
		{
			key = "t";
		}
		else if (six.contains(slot))
		{
			key = "6";
		}
		else if (inFive && inSeven)
		{
			key = now - landed.getOrDefault("5", 0L) <= BURST_MS ? "5" : "7";
		}
		else if (inFive)
		{
			key = "5";
		}
		else if (inSeven)
		{
			key = "7";
		}
		if (key == null)
		{
			return;
		}
		// A hotkey's first click: the script has already picked all of its slots and the rest of the clicks are
		// on their way (55 ms apart), so count them all as going on now. Otherwise the reminder would show the
		// half-swapped states in between (e.g. the new weapon with the old amulet) before the end result.
		if (now - landed.getOrDefault(key, 0L) > BURST_MS)
		{
			swapKey = key;
			notTaken.clear();
			lastTaken = slot;
			takenAt = now;
			for (int s : slotsOf(key))
			{
				if (s != slot && ids[s] > 0)
				{
					notTaken.put(s, ids[s]);
					prediction.predict(ids[s], s);
				}
			}
		}
		landed.put(key, now);
	}

	/**
	 * The script clicks a swap's items in inventory order, so once a later one is taken, any before it was missed; the
	 * last ones are after a while. Not if the item has left its slot.
	 */
	private void updateMissed(ItemContainer inv)
	{
		missed.clear();
		long ago = System.currentTimeMillis() - takenAt;
		if (ago > MISSED_FOR_MS || inv == null)
		{
			notTaken.clear();
			return;
		}
		notTaken.entrySet().removeIf(e ->
		{
			Item item = inv.getItem(e.getKey());
			return item == null || item.getId() != e.getValue();
		});
		for (int slot : notTaken.keySet())
		{
			if (slot < lastTaken || ago > MISSED_MS)
			{
				missed.add(slot);
			}
		}
	}

	private List<Integer> slotsOf(String key)
	{
		switch (key)
		{
			case "t":
				return new ArrayList<>(t);
			case "6":
				return new ArrayList<>(six);
			case "5":
				return new ArrayList<>(five);
			default:
				return new ArrayList<>(seven);
		}
	}

	/** How long ago (ms) a click marked for this hotkey last landed, or a large number if never. */
	long landedAgo(String key)
	{
		Long at = landed.get(key);
		return at == null ? Long.MAX_VALUE : System.currentTimeMillis() - at;
	}

	/** The hotkey item (TBOW, ACB, CHINS, BUCKLER, SCYTHE, CLAWS, BULWARK) in this inventory slot, or null. */
	String kindAt(int slot)
	{
		if (slot < 0 || slot >= names.length || names[slot] == null)
		{
			return null;
		}
		for (String kind : new String[]{TBOW, ACB, CHINS, BUCKLER, CLAWS, SCYTHE, BULWARK})
		{
			if (matches(names[slot], kind))
			{
				return kind;
			}
		}
		return null;
	}

	private int find(String kind)
	{
		for (int slot = 0; slot < names.length; slot++)
		{
			if (names[slot] != null && matches(names[slot], kind))
			{
				return slot;
			}
		}
		return -1;
	}

	private String name(int itemId)
	{
		return itemId <= 0 ? null : itemManager.getItemComposition(itemId).getName().toLowerCase();
	}

	private static boolean matches(String name, String kind)
	{
		// Any Scythe of vitur (e.g. sanguine), so anywhere in the name; the rest by how the name starts
		return kind.equals(SCYTHE) ? name.contains(SCYTHE) : name.startsWith(kind);
	}

	/** Which of the hotkey weapons this is, or null. */
	static String kindOf(String name)
	{
		if (name == null)
		{
			return null;
		}
		for (String kind : new String[]{TBOW, ACB, CHINS, CLAWS, SCYTHE, BULWARK})
		{
			if (matches(name, kind))
			{
				return kind;
			}
		}
		return null;
	}

	static boolean isWeapon(String name)
	{
		return kindOf(name) != null;
	}

	private static boolean isRanged(String kind)
	{
		return TBOW.equals(kind) || ACB.equals(kind) || CHINS.equals(kind);
	}

	private static boolean isMelee(String kind)
	{
		return CLAWS.equals(kind) || SCYTHE.equals(kind) || BULWARK.equals(kind);
	}
}
