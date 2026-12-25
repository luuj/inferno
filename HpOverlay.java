package net.runelite.client.plugins.inferno;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import net.runelite.api.HitsplatID;
import net.runelite.api.NPC;
import net.runelite.api.Point;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;

/**
 * A small hp over the Inferno's monsters: bats, big blobs, meleers, rangers, magers, Jads and Zuk (size 12, on the
 * line above the tick counter), like the Fractured Archive's: "HP: 940/1200 (79%)" in green. Zuk's and a Jad's turn
 * red within 5% above a phase point: Zuk's Jad at 480 and his enrage and healers at 240, a Jad's healers at half.
 * A meleer's, ranger's or mager's is red at 45 hp or less.
 *
 * Each starts full (half if a mager revived it), then every hit and heal on it is counted. Its health bar only gives
 * a rough share, but it's checked every tick it shows, so a missed hit is put roughly right. Only monsters that spawn
 * while the plugin is on are shown.
 */
class HpOverlay extends Overlay
{
	private static final Color COLOR = Color.GREEN;
	private static final Color RED = Color.RED;
	/** Red within this share (%) of full hp above a phase point. */
	private static final int NEAR_PHASE = 5;
	private static final float SIZE = 12f;

	/** Full hp by name (lower case). */
	private static final Map<String, Integer> FULL_HP = Map.of(
		"jal-mejrah", 25,
		"jal-ak", 40,
		"jal-imkot", 75,
		"jal-xil", 125,
		"jal-zek", 220,
		"jaltok-jad", 350,
		"tzkal-zuk", 1200);
	/** The hp something happens at. */
	private static final Map<String, int[]> PHASES = Map.of(
		"jaltok-jad", new int[]{175},
		"tzkal-zuk", new int[]{480, 240});
	private static final int[] NO_PHASES = {};
	/** Red at this hp or less, for these. */
	private static final int LOW_HP = 45;
	private static final Set<String> LOW_HP_NAMES = Set.of("jal-imkot", "jal-xil", "jal-zek");

	private static final class Hp
	{
		private final int max;
		private final int[] phases;
		/** Red at this hp or less (-1: never). */
		private final int low;
		private int current;

		private Hp(int max, int current, int[] phases, int low)
		{
			this.max = max;
			this.phases = phases;
			this.current = current;
			this.low = low;
		}
	}

	private final InfernoConfig config;
	private final Map<NPC, Hp> monsters = new HashMap<>();

	@Inject
	private HpOverlay(InfernoConfig config)
	{
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		setPriority(PRIORITY_HIGH);
	}

	void reset()
	{
		monsters.clear();
	}

	/** @param revived brought back by a mager, with half its hp (rounded up) */
	void onSpawn(NPC npc, boolean revived)
	{
		String name = npc.getName() == null ? "" : npc.getName().toLowerCase();
		Integer full = FULL_HP.get(name);
		if (full != null)
		{
			monsters.put(npc, new Hp(full, revived ? (full + 1) / 2 : full, PHASES.getOrDefault(name, NO_PHASES),
				LOW_HP_NAMES.contains(name) ? LOW_HP : -1));
		}
	}

	void onDespawn(NPC npc)
	{
		monsters.remove(npc);
	}

	void onHitsplat(NPC npc, int type, int amount)
	{
		Hp hp = monsters.get(npc);
		if (hp != null)
		{
			int change = type == HitsplatID.HEAL ? amount : -amount;
			hp.current = Math.max(0, Math.min(hp.max, hp.current + change));
		}
	}

	/** Once a tick: keeps each count within what its health bar shows. */
	void onGameTick()
	{
		for (Map.Entry<NPC, Hp> entry : monsters.entrySet())
		{
			int ratio = entry.getKey().getHealthRatio();
			int scale = entry.getKey().getHealthScale();
			if (ratio >= 0 && scale > 0)
			{
				Hp hp = entry.getValue();
				hp.current = Math.max(lowest(ratio, scale, hp.max), Math.min(highest(ratio, scale, hp.max), hp.current));
			}
		}
	}

	/** The least hp a health bar at ratio/scale can mean. The game sends 1 + (scale - 1) * hp / max, or 0 at 0 hp. */
	static int lowest(int ratio, int scale, int max)
	{
		if (ratio == 0)
		{
			return 0;
		}
		return ratio == 1 || scale == 1 ? 1 : (max * (ratio - 1) + scale - 2) / (scale - 1);
	}

	/** The most hp a health bar at ratio/scale can mean. */
	static int highest(int ratio, int scale, int max)
	{
		if (ratio == 0)
		{
			return 0;
		}
		return scale == 1 ? max : Math.min(max, (max * ratio - 1) / (scale - 1));
	}

	/** Low, or just above a phase point. */
	private static boolean isRed(Hp hp)
	{
		if (hp.current <= hp.low)
		{
			return true;
		}
		for (int phase : hp.phases)
		{
			if (hp.current > phase && (hp.current - phase) * 100 <= hp.max * NEAR_PHASE)
			{
				return true;
			}
		}
		return false;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.monsterHp() || monsters.isEmpty())
		{
			return null;
		}

		Font oldFont = graphics.getFont();
		Font counterFont = config.font().getFont();
		int lineHeight = graphics.getFontMetrics(counterFont).getHeight();
		graphics.setFont(counterFont.deriveFont(SIZE));
		for (Map.Entry<NPC, Hp> entry : monsters.entrySet())
		{
			NPC npc = entry.getKey();
			Hp hp = entry.getValue();
			if (InfernoPlugin.reallyDead(npc))
			{
				continue;
			}
			// The share is rounded up, so it only reads 0 at 0
			String text = "HP: " + hp.current + "/" + hp.max + " (" + (hp.current * 100 + hp.max - 1) / hp.max + "%)";
			Point anchor = npc.getCanvasTextLocation(graphics, text, config.textZ());
			if (anchor != null)
			{
				OverlayUtil.renderTextLocation(graphics, new Point(anchor.getX(), anchor.getY() - lineHeight), text,
					isRed(hp) ? RED : COLOR);
			}
		}
		graphics.setFont(oldFont);
		return null;
	}
}
