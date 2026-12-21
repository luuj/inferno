package net.runelite.client.plugins.inferno;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * For the Inferno AHK: a small square, with a black border, in a corner of each inventory slot a hotkey should
 * click (see HotkeyPlan). The corner says which hotkey: t top-left, 6 top-right, 5 bottom-left, 7 bottom-right
 * (only the top 2 rows and row 3 slots 1-2 are marked; the pink square sits just right of the last slot). The colour says
 * which item: Ascension crossbows 00FFFF, chins and twisted buckler FFFFFF, dragon claws FF00FF, twisted bow
 * 00FF00, scythe FF0000, anything else (5's armour) blue 0000FF.
 * Also pink (FF0080) just right of the last slot (row 7, slot 4), level with its bottom-right marker spot,
 * whenever markers are being drawn (whatever is in that slot), so the
 * script knows the inventory is showing and the plugin is running.
 * Only in the Inferno, while the inventory is showing.
 */
class SetMarkerOverlay extends Overlay
{
	private static final java.util.Map<String, Color> ITEM_COLORS = java.util.Map.of(
		HotkeyPlan.ACB, new Color(0x00FFFF),
		HotkeyPlan.CHINS, new Color(0xFFFFFF),
		HotkeyPlan.BUCKLER, new Color(0xFFFFFF),
		HotkeyPlan.TBOW, new Color(0x00FF00),
		HotkeyPlan.SCYTHE, new Color(0xFF0000),
		HotkeyPlan.CLAWS, new Color(0xFF00FF));
	private static final Color OTHER = new Color(0x0000FF);
	private static final Color ALIVE = new Color(0xFF0080);
	// Size and inset (game pixels) in the slot's corner, and the black border around it
	private static final int SIZE = 5;
	private static final int INSET = 2;
	private static final int BORDER = 1;
	// The pink square's gap from the last slot's right edge
	private static final int ALIVE_GAP = 4;

	private final Client client;
	private final InfernoPlugin plugin;
	private final InfernoConfig config;

	@Inject
	private SetMarkerOverlay(Client client, InfernoPlugin plugin, InfernoConfig config)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		HotkeyPlan plan = plugin.hotkeyPlan;
		if (!config.hotkeyMarkers() || !plugin.hotkeysActive() || plan == null)
		{
			return null;
		}
		Widget items = client.getWidget(InterfaceID.Inventory.ITEMS);
		if (items == null || items.isHidden())
		{
			return null;
		}

		mark(graphics, items, plan, plan.t, false, false);
		mark(graphics, items, plan, plan.six, true, false);
		mark(graphics, items, plan, plan.five, false, true);
		mark(graphics, items, plan, plan.seven, true, true);
		// The "markers are on" square, just right of the last slot (row 7, slot 4) on the inventory's edge, so
		// it shows whatever is in your inventory. Placed from any slot with an item in it (slots are 42x36
		// apart): an empty slot has no position, and the inventory panel's own corner isn't slot 1's.
		Point first = firstSlot(items);
		if (first != null)
		{
			draw(graphics, first.x + 3 * 42 + 36 + ALIVE_GAP, first.y + 6 * 36 + 32 - INSET - SIZE, ALIVE);
		}
		return null;
	}

	private void mark(Graphics2D graphics, Widget items, HotkeyPlan plan, List<Integer> slots, boolean right, boolean bottom)
	{
		for (int slot : slots)
		{
			Rectangle b = bounds(items, slot);
			if (b != null)
			{
				String kind = plan.kindAt(slot);
				square(graphics, b, kind == null ? OTHER : ITEM_COLORS.getOrDefault(kind, OTHER), right, bottom);
			}
		}
	}

	private static void square(Graphics2D graphics, Rectangle b, Color color, boolean right, boolean bottom)
	{
		int x = right ? b.x + b.width - INSET - SIZE : b.x + INSET;
		int y = bottom ? b.y + b.height - INSET - SIZE : b.y + INSET;
		draw(graphics, x, y, color);
	}

	private static void draw(Graphics2D graphics, int x, int y, Color color)
	{
		// The border tells the script it's a marker, not the lava or an item that happens to be that colour
		graphics.setColor(Color.BLACK);
		graphics.fillRect(x - BORDER, y - BORDER, SIZE + 2 * BORDER, SIZE + 2 * BORDER);
		graphics.setColor(color);
		graphics.fillRect(x, y, SIZE, SIZE);
	}

	/** Where slot 1's top-left corner is, worked out from the first slot with an item in it; null if none. */
	private static Point firstSlot(Widget items)
	{
		for (int slot = 0; slot < 28; slot++)
		{
			Rectangle b = bounds(items, slot);
			if (b != null && b.width > 0)
			{
				return new Point(b.x - (slot % 4) * 42, b.y - (slot / 4) * 36);
			}
		}
		return null;
	}

	private static Rectangle bounds(Widget items, int slot)
	{
		Widget w = items.getChild(slot);
		return w == null || w.isHidden() ? null : w.getBounds();
	}
}
