package net.runelite.client.plugins.inferno;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.ComponentConstants;

/**
 * Above the chat box, on the right, in one row: "5 [icon]   6 [icon]   t [icon]", the weapon each of the
 * Inferno AHK's hotkeys switches you to (see HotkeyPlan), each in its own spot (5, 6, t, 7); a key with nothing
 * to switch to right now (e.g. 6 in melee) is a dimmed square. When your chest piece doesn't match your amulet
 * (after flicking tank gear with 7), 7 flashes with the chest piece it puts back. Each is lightly tinted, and its
 * key coloured, with that item's marker colour in the inventory. A key is crossed out when pressing it now would
 * click nothing (not while a swap is still going through). Hidden with any other weapon.
 */
class HotkeyReminderOverlay extends Overlay
{
	private static final Map<String, Integer> ICONS = Map.of(
		HotkeyPlan.CHINS, ItemID.CHINCHOMPA_BLACK,
		HotkeyPlan.ACB, ItemID.ASCENSION_CROSSBOWS,
		HotkeyPlan.TBOW, ItemID.TWISTED_BOW,
		HotkeyPlan.CLAWS, ItemID.DRAGON_CLAWS,
		HotkeyPlan.SCYTHE, ItemID.SCYTHE_OF_VITUR_BL,  // Sanguine scythe of vitur
		HotkeyPlan.BULWARK, ItemID.DINHS_BULWARK_ORNAMENT);  // Dinh's blazing bulwark
	// Each item's marker colour
	private static final Map<String, Color> COLORS = Map.of(
		HotkeyPlan.ACB, new Color(0x00FFFF),
		HotkeyPlan.CHINS, new Color(0xFFFFFF),
		HotkeyPlan.TBOW, new Color(0x00FF00),
		HotkeyPlan.SCYTHE, new Color(0xFF0000),
		HotkeyPlan.CLAWS, new Color(0xFF00FF),
		HotkeyPlan.BULWARK, new Color(0xFF8000));

	private static final int PAD = 6;
	// Between a key and its icon, and between the two pairs
	private static final int KEY_GAP = 3;
	private static final int PAIR_GAP = 16;
	// Inventory icon size
	private static final int ICON_W = 36;
	private static final int ICON_H = 32;
	// How strong the tint is (out of 255)
	private static final int TINT_ALPHA = 60;
	// 7 (chest piece doesn't match your amulet): flashes between a strong and a faint tint
	private static final Color SEVEN_COLOR = new Color(0xFFC800);
	// A key with nothing to switch to right now
	private static final Color EMPTY_COLOR = new Color(0x606060);
	private static final int FLASH_ALPHA = 200;
	private static final int FLASH_MS = 300;
	// When a click marked for a hotkey lands, its square fills with its colour this long, then fades back over
	// LANDED_FADE_MS
	private static final int LANDED_MS = 300;
	private static final int LANDED_FADE_MS = 200;
	private static final int LANDED_ALPHA = 230;
	// 7 stays hidden from a 5 swap's first click until this long after its last (the clicks are up to 155 ms
	// apart)
	private static final int SETTLE_MS = 250;

	private final InfernoPlugin plugin;
	private final InfernoConfig config;
	private final ItemManager itemManager;
	private final Map<Integer, BufferedImage> icons = new HashMap<>();

	@Inject
	private HotkeyReminderOverlay(InfernoPlugin plugin, InfernoConfig config, ItemManager itemManager)
	{
		super(plugin);
		this.plugin = plugin;
		this.config = config;
		this.itemManager = itemManager;
		setPosition(OverlayPosition.ABOVE_CHATBOX_RIGHT);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		HotkeyPlan plan = plugin.hotkeyPlan;
		if (!config.hotkeyReminder() || !plugin.inInferno() || plan == null)
		{
			return null;
		}
		String t = plan.tTarget();
		List<String> sixTargets = plan.sixTargets();
		// 6's icon is the weapon (not the buckler that comes with the chins)
		String six = sixTargets.isEmpty() ? null : sixTargets.get(0);
		String five = plan.fiveWeapon;
		// No 7 during a 5 swap (and just after): partway through, the chest piece doesn't match the amulet yet,
		// which would flash 7 up for a moment
		int seven = plan.landedAgo("5") < SETTLE_MS ? 0 : plan.sevenItem;
		if (five == null && six == null && t == null && seven == 0)
		{
			return null;
		}

		// Bold keys, easier to read at a glance
		graphics.setFont(FontManager.getRunescapeBoldFont());
		FontMetrics fm = graphics.getFontMetrics();
		// Every key always has its own spot (5, 6, t, 7, left to right), so nothing moves around: a key with
		// nothing to switch to right now is an empty, dimmed square
		int keys = fm.stringWidth("5") + fm.stringWidth("6") + fm.stringWidth("t") + fm.stringWidth("7");
		int width = PAD + keys + 4 * (KEY_GAP + ICON_W) + 3 * PAIR_GAP + PAD;
		int height = PAD + ICON_H + PAD;

		int x = PAD;
		x = five != null
			? pair(graphics, fm, x, "5", COLORS.get(five), icon(ICONS.get(five)), height, plan.doesNothing("5"), TINT_ALPHA, plan)
			: empty(graphics, fm, x, "5", height, plan);
		x += PAIR_GAP;
		x = six != null
			? pair(graphics, fm, x, "6", COLORS.get(six), icon(ICONS.get(six)), height, plan.doesNothing("6"), TINT_ALPHA, plan)
			: empty(graphics, fm, x, "6", height, plan);
		x += PAIR_GAP;
		x = t != null
			? pair(graphics, fm, x, "t", COLORS.get(t), icon(ICONS.get(t)), height, plan.doesNothing("t"), TINT_ALPHA, plan)
			: empty(graphics, fm, x, "t", height, plan);
		x += PAIR_GAP;
		if (seven != 0)
		{
			// Flashes: the tint switches between strong and faint every FLASH_MS
			boolean on = (System.currentTimeMillis() / FLASH_MS) % 2 == 0;
			pair(graphics, fm, x, "7", SEVEN_COLOR, seven > 0 ? icon(seven) : null, height, plan.doesNothing("7"),
				on ? FLASH_ALPHA : TINT_ALPHA, plan);
		}
		else
		{
			empty(graphics, fm, x, "7", height, plan);
		}
		return new Dimension(width, height);
	}

	/** A key with nothing to switch to right now: its square, dimmed, with no icon. */
	private int empty(Graphics2D graphics, FontMetrics fm, int x, String key, int height, HotkeyPlan plan)
	{
		return pair(graphics, fm, x, key, EMPTY_COLOR, null, height, false, 0, plan);
	}

	private BufferedImage icon(int itemId)
	{
		return icons.computeIfAbsent(itemId, itemManager::getImage);
	}

	/** Draws a key and an icon from x, tinted with the key's colour; returns where it ends. */
	private int pair(Graphics2D graphics, FontMetrics fm, int x, String key, Color color, BufferedImage icon,
		int height, boolean missing, int tintAlpha, HotkeyPlan plan)
	{
		// Just clicked: filled with the key's colour, fading back to normal
		long ago = plan.landedAgo(key);
		boolean landed = ago < LANDED_MS + LANDED_FADE_MS;
		if (landed)
		{
			int a = ago < LANDED_MS ? LANDED_ALPHA
				: (int) (LANDED_ALPHA - (LANDED_ALPHA - tintAlpha) * (ago - LANDED_MS) / LANDED_FADE_MS);
			tintAlpha = Math.max(tintAlpha, a);
		}
		int w = fm.stringWidth(key) + KEY_GAP + ICON_W;
		// Each reminder is its own square: dark background, the key's colour as a tint, and a bold border in
		// that colour between two dark lines, so it stands out against anything behind it
		int bx = x - PAD, bw = w + 2 * PAD;
		graphics.setColor(ComponentConstants.STANDARD_BACKGROUND_COLOR);
		graphics.fillRect(bx, 0, bw, height);
		graphics.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), tintAlpha));
		graphics.fillRect(bx, 0, bw, height);
		graphics.setStroke(new BasicStroke(1));
		graphics.setColor(Color.BLACK);
		graphics.drawRect(bx, 0, bw - 1, height - 1);
		graphics.drawRect(bx + 3, 3, bw - 7, height - 7);
		graphics.setColor(color);
		graphics.drawRect(bx + 1, 1, bw - 3, height - 3);
		graphics.drawRect(bx + 2, 2, bw - 5, height - 5);

		// The key, centred on the icon's height, with a shadow like other overlay text
		int textY = PAD + (ICON_H + fm.getAscent() - fm.getDescent()) / 2;
		if (landed)
		{
			// On its own colour the key is drawn black, so it still shows
			graphics.setColor(Color.BLACK);
			graphics.drawString(key, x, textY);
		}
		else
		{
			graphics.setColor(Color.BLACK);
			graphics.drawString(key, x + 1, textY + 1);
			graphics.setColor(color);
			graphics.drawString(key, x, textY);
		}
		x += fm.stringWidth(key) + KEY_GAP;

		if (icon != null)
		{
			graphics.drawImage(icon, x, PAD, null);
		}
		if (missing)
		{
			// Not in your inventory: a white cross, dark underneath so it shows on any icon
			int x2 = x + ICON_W - 4, y1 = PAD + 2, y2 = PAD + ICON_H - 2;
			graphics.setStroke(new BasicStroke(4));
			graphics.setColor(Color.BLACK);
			graphics.drawLine(x + 4, y1, x2, y2);
			graphics.drawLine(x + 4, y2, x2, y1);
			graphics.setStroke(new BasicStroke(2));
			graphics.setColor(Color.WHITE);
			graphics.drawLine(x + 4, y1, x2, y2);
			graphics.drawLine(x + 4, y2, x2, y1);
		}
		return x + ICON_W;
	}
}
