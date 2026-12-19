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
		if (config.zukLava() && !plugin.lavaBalls.isEmpty())
		{
			renderLava(graphics);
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

	/** On the ground under each meleer: ticks until it digs. */
	private void renderDigTimers(Graphics2D graphics)
	{
		Font oldFont = graphics.getFont();
		graphics.setFont(config.font().getFont().deriveFont(12f));
		for (net.runelite.api.NPC npc : plugin.meleerDigs.keySet())
		{
			int ticks = plugin.getDigTicks(npc);
			if (ticks <= 0)
			{
				continue;
			}
			String text = Integer.toString(ticks);
			// On the ground at its centre, well below the attack counter over its head
			Point textLoc = net.runelite.api.Perspective.getCanvasTextLocation(client, graphics, npc.getLocalLocation(), text, 0);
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

	/**
	 * Zuk healers' lava balls: the tiles of their 3x3 on your row only (the one you walk along, nearest
	 * Zuk), each with the ticks until it's next hit; a second, later hit on the tile behind it.
	 */
	private void renderLava(Graphics2D graphics)
	{
		net.runelite.api.WorldView wv = client.getTopLevelWorldView();
		net.runelite.api.Player me = client.getLocalPlayer();
		if (wv == null || me == null)
		{
			return;
		}
		net.runelite.api.coords.WorldPoint mine = me.getWorldLocation();
		Font oldFont = graphics.getFont();
		// Small: there are a lot of balls
		graphics.setFont(config.font().getFont().deriveFont(12f));
		// Each tile on your row a ball will hit: the landing ticks of the balls hitting it (at most 2
		// different ones in the logs). The soonest is shown on the tile; a later one on the tile right
		// behind it (one row further from Zuk), so neither hides the other.
		java.util.Map<Integer, java.util.TreeSet<Integer>> tiles = new java.util.HashMap<>();
		for (net.runelite.api.coords.WorldPoint target : plugin.lavaBalls.keySet())
		{
			int ticks = plugin.getLavaTicks(target);
			if (ticks <= 0 || target.getPlane() != mine.getPlane() || Math.abs(target.getY() - mine.getY()) > 1)
			{
				continue;
			}
			for (int dx = -1; dx <= 1; dx++)
			{
				tiles.computeIfAbsent(target.getX() + dx, k -> new java.util.TreeSet<>()).add(ticks);
			}
		}
		// Which way is "behind": away from Zuk
		int behindDy = -1;
		for (net.runelite.api.NPC npc : wv.npcs())
		{
			if (npc != null && "TzKal-Zuk".equalsIgnoreCase(npc.getName()))
			{
				behindDy = npc.getWorldLocation().getY() > mine.getY() ? -1 : 1;
				break;
			}
		}
		for (java.util.Map.Entry<Integer, java.util.TreeSet<Integer>> tile : tiles.entrySet())
		{
			renderLavaTile(graphics, wv, tile.getKey(), mine.getY(), mine.getPlane(), tile.getValue().first());
			if (tile.getValue().size() > 1)
			{
				renderLavaTile(graphics, wv, tile.getKey(), mine.getY() + behindDy, mine.getPlane(), tile.getValue().last());
			}
		}
		graphics.setFont(oldFont);
	}

	private void renderLavaTile(Graphics2D graphics, net.runelite.api.WorldView wv, int x, int y, int plane, int ticks)
	{
		net.runelite.api.coords.LocalPoint lp = net.runelite.api.coords.LocalPoint.fromWorld(wv,
			new net.runelite.api.coords.WorldPoint(x, y, plane));
		if (lp == null)
		{
			return;
		}
		java.awt.Polygon poly = net.runelite.api.Perspective.getCanvasTilePoly(client, lp);
		if (poly != null)
		{
			OverlayUtil.renderPolygon(graphics, poly, new java.awt.Color(255, 0, 0, 115),
				new java.awt.Color(255, 0, 0, 40), new java.awt.BasicStroke(1));
		}
		String text = Integer.toString(ticks);
		Point textLoc = net.runelite.api.Perspective.getCanvasTextLocation(client, graphics, lp, text, 0);
		if (textLoc != null)
		{
			// 1: the tick it hits (3 ticks after the throw, 5 of 5 in the logs)
			OverlayUtil.renderTextLocation(graphics, textLoc, text, ticks == 1 ? java.awt.Color.YELLOW : java.awt.Color.WHITE);
		}
	}
}
