package net.runelite.client.plugins.inferno;

import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.Point;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;

class InfernoOverlay extends Overlay
{
	private final InfernoPlugin plugin;
	private final InfernoConfig config;

	private final net.runelite.api.Client client;

	@Inject
	private InfernoOverlay(InfernoPlugin plugin, InfernoConfig config, net.runelite.api.Client client)
	{
		this.plugin = plugin;
		this.client = client;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
		setPriority(PRIORITY_HIGH);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (config.healerHighlight())
		{
			renderHealers(graphics);
		}
		if (config.meleerDigTimer() && !plugin.meleerDigs.isEmpty())
		{
			renderDigTimers(graphics);
		}
		if (!config.tickCounters() || plugin.npcInfos.isEmpty())
		{
			return null;
		}

		Font oldFont = graphics.getFont();
		graphics.setFont(config.font().getFont());
		int zOffset = config.textZ();

		// Expired counters are removed on the game tick; render only reads them
		for (NpcInfo info : plugin.npcInfos.values())
		{
			if (info.ticks <= 0)
			{
				continue;
			}
			String text = Integer.toString(info.ticks);
			Point textLoc = info.npc.getCanvasTextLocation(graphics, text, zOffset);
			if (textLoc != null)
			{
				OverlayUtil.renderTextLocation(graphics, textLoc, text, info.color);
			}
		}

		graphics.setFont(oldFont);
		return null;
	}

	/** Just under each meleer's attack counter: ticks until it digs. */
	private void renderDigTimers(Graphics2D graphics)
	{
		Font oldFont = graphics.getFont();
		// Just below the big attack counter's text: its descent, plus this text's own height
		Font small = config.font().getFont().deriveFont(12f);
		int counterHeight = graphics.getFontMetrics(config.font().getFont()).getDescent()
			+ graphics.getFontMetrics(small).getAscent();
		graphics.setFont(small);
		for (net.runelite.api.NPC npc : plugin.meleerDigs.keySet())
		{
			int ticks = plugin.getDigTicks(npc);
			if (ticks <= 0)
			{
				continue;
			}
			String text = Integer.toString(ticks);
			// Right under where its attack counter is drawn, on screen: the ground under it can line up with
			// its head when the camera looks down from above
			Point counterLoc = npc.getCanvasTextLocation(graphics, text, config.textZ());
			Point textLoc = counterLoc == null ? null
				: new Point(counterLoc.getX(), counterLoc.getY() + counterHeight + 2);
			if (textLoc != null)
			{
				// Orange: exact (its first dig). Yellow: the earliest it can dig after a reset (40-60)
				OverlayUtil.renderTextLocation(graphics, textLoc, text,
					plugin.meleerDigEarliest.contains(npc) ? java.awt.Color.YELLOW : java.awt.Color.ORANGE);
			}
		}
		graphics.setFont(oldFont);
	}

	/** Healers (Yt-HurKot for a Jad, Jal-MejJak for Zuk): their tile red while healing, green once tagged. */
	private void renderHealers(Graphics2D graphics)
	{
		net.runelite.api.WorldView wv = client.getTopLevelWorldView();
		net.runelite.api.Player me = client.getLocalPlayer();
		if (wv == null || me == null)
		{
			return;
		}
		for (net.runelite.api.NPC npc : wv.npcs())
		{
			String healing = npc == null || InfernoPlugin.reallyDead(npc) ? null
				: "Yt-HurKot".equalsIgnoreCase(npc.getName()) ? "JalTok-Jad"
				: "Jal-MejJak".equalsIgnoreCase(npc.getName()) ? "TzKal-Zuk"
				: null;
			if (healing == null)
			{
				continue;
			}
			java.awt.Color c;
			if (healing.equals("TzKal-Zuk"))
			{
				// Zuk's healers target no one: read from their projectiles and your hits
				Boolean tagged = plugin.zukHealers.get(npc);
				if (tagged == null)
				{
					continue;
				}
				c = tagged ? java.awt.Color.GREEN : java.awt.Color.RED;
			}
			else
			{
				net.runelite.api.Actor target = npc.getInteracting();
				if (target == me)
				{
					c = java.awt.Color.GREEN;
				}
				else if (target instanceof net.runelite.api.NPC && healing.equalsIgnoreCase(target.getName()))
				{
					c = java.awt.Color.RED;
				}
				else
				{
					continue;
				}
			}
			// Its tile(s): the true tile, not where it's drawn mid-step
			net.runelite.api.coords.LocalPoint lp = net.runelite.api.coords.LocalPoint.fromWorld(wv, npc.getWorldLocation());
			if (lp == null)
			{
				continue;
			}
			int size = npc.getComposition() != null ? npc.getComposition().getSize() : 1;
			// The NPC's world location is its south-west tile; the area poly wants the centre
			lp = lp.plus((size - 1) * net.runelite.api.Perspective.LOCAL_TILE_SIZE / 2,
				(size - 1) * net.runelite.api.Perspective.LOCAL_TILE_SIZE / 2);
			java.awt.Polygon poly = net.runelite.api.Perspective.getCanvasTileAreaPoly(client, lp, size);
			if (poly != null)
			{
				OverlayUtil.renderPolygon(graphics, poly, c,
					new java.awt.Color(c.getRed(), c.getGreen(), c.getBlue(), 40), new java.awt.BasicStroke(2));
			}
		}
	}
}
