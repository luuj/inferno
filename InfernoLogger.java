package net.runelite.client.plugins.inferno;

import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.HeadIcon;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Projectile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;

/**
 * Temporary logger: [IN t<tick>] lines in client.log, now only for the big blob (animations, line of sight drawn
 * several ways, counters, projectiles) and the Jad/Zuk healers (what they target, their projectiles, where
 * you stand while Zuk's are up), plus your prayer, hits on you and the wave messages.
 */
@Slf4j
class InfernoLogger
{
	private static final Set<String> NAMES = Set.of("jal-nib", "jal-mejrah", "jal-ak", "jal-akrek-mej", "jal-akrek-xil",
		"jal-akrek-ket", "jal-imkot", "jal-xil", "jal-zek", "jaltok-jad", "yt-hurkot", "tzkal-zuk", "jal-mejjak",
		"ancestral glyph");
	private static final int BLOB_RANGE = 15;

	private final Client client;
	private final Map<NPC, NpcInfo> npcInfos;

	private final Map<NPC, String> lastState = new WeakHashMap<>();
	private final Map<NPC, Integer> lastAttack = new WeakHashMap<>();
	private final Set<Projectile> seenProjectiles = java.util.Collections.newSetFromMap(new WeakHashMap<>());
	private HeadIcon lastPrayer;

	InfernoLogger(Client client, Map<NPC, NpcInfo> npcInfos)
	{
		this.client = client;
		this.npcInfos = npcInfos;
	}

	static boolean isInferno(NPC npc)
	{
		return npc.getName() != null && NAMES.contains(npc.getName().toLowerCase());
	}

	/** Still logged: the big blob (to refine its counter) and the Jad/Zuk healers. */
	private static final Set<String> TRACKED = Set.of("jal-ak", "yt-hurkot", "jal-mejjak");

	private static boolean tracked(NPC npc)
	{
		return npc.getName() != null && TRACKED.contains(npc.getName().toLowerCase());
	}

	/** The Inferno (region 9043), through the instance. */
	boolean inInferno()
	{
		Player me = client.getLocalPlayer();
		if (me == null || me.getLocalLocation() == null)
		{
			return false;
		}
		WorldPoint wp = WorldPoint.fromLocalInstance(client, me.getLocalLocation());
		return wp != null && wp.getRegionID() == INFERNO_REGION;
	}

	private static final int INFERNO_REGION = 9043;

	private int tick()
	{
		return client.getTickCount();
	}

	private String hp(NPC npc)
	{
		int scale = npc.getHealthScale();
		return scale > 0 ? npc.getHealthRatio() + "/" + scale : "?";
	}

	private String where(NPC npc)
	{
		Player me = client.getLocalPlayer();
		WorldView wv = client.getTopLevelWorldView();
		WorldPoint mine = me == null ? null : me.getWorldLocation();
		int dist = mine == null ? -1 : npc.getWorldArea().distanceTo(mine);
		boolean los = wv != null && mine != null && NpcLineOfSight.hasLos(wv, npc, mine);
		return "at " + npc.getWorldLocation() + " dist " + dist + " los " + los;
	}

	void onSpawn(NPC npc)
	{
		if (tracked(npc))
		{
			log.info("[IN t{}] spawn {} ({}) idx {} {} me {}", tick(), npc.getName(), npc.getId(), npc.getIndex(), where(npc),
				client.getLocalPlayer() == null ? null : client.getLocalPlayer().getWorldLocation());
		}
	}

	void onCounterRemoved(NPC npc, String why)
	{
		// No longer logged
	}

	void onDespawn(NPC npc)
	{
		if (tracked(npc))
		{
			log.info("[IN t{}] despawn {} idx {} {} dead {}", tick(), npc.getName(), npc.getIndex(), where(npc), npc.isDead());
		}
	}

	void onAnimation(NPC npc, int animation)
	{
		if (!tracked(npc))
		{
			return;
		}
		Integer last = lastAttack.get(npc);
		String gap = last == null ? "-" : String.valueOf(tick() - last);
		if (animation != -1)
		{
			lastAttack.put(npc, tick());
		}
		NpcInfo info = npcInfos.get(npc);
		log.info("[IN t{}] anim {} idx {} -> {} (since last anim {}) hp {} {} counter {} prayer {}", tick(), npc.getName(),
			npc.getIndex(), animation, gap, hp(npc), where(npc), info == null ? 0 : info.ticks, prayer());
	}

	private HeadIcon prayer()
	{
		Player me = client.getLocalPlayer();
		return me == null ? null : me.getOverheadIcon();
	}

	/** Once per tick, after the counters update. */
	void onTick()
	{
		if (!inInferno())
		{
			return;
		}
		HeadIcon prayer = prayer();
		if (prayer != lastPrayer)
		{
			log.info("[IN t{}] prayer {} -> {}", tick(), lastPrayer, prayer);
			lastPrayer = prayer;
		}

		WorldView wv = client.getTopLevelWorldView();
		Player me = client.getLocalPlayer();
		if (wv == null || me == null)
		{
			return;
		}
		WorldPoint mine = me.getWorldLocation();
		// While Zuk's healers are up: where you stand every tick, to measure their lava balls' splash
		for (NPC npc : wv.npcs())
		{
			if (npc != null && "jal-mejjak".equalsIgnoreCase(npc.getName()))
			{
				log.info("[IN t{}] me at {}", tick(), mine);
				break;
			}
		}
		for (NPC npc : wv.npcs())
		{
			if (npc == null || !isInferno(npc))
			{
				continue;
			}
			String name = npc.getName().toLowerCase();
			String state;
			if (name.equals("jal-ak"))
			{
				boolean los = NpcLineOfSight.canAttack(wv, npc, mine, BLOB_RANGE);
				NpcInfo info = npcInfos.get(npc);
				// Line of sight drawn five ways, to see which matches when blobs really attack: from you to its
				// closest tile (what the plugin uses), from its closest tile to you, from any of its tiles, and
				// from / to its south-west tile
				state = "can-attack " + los + " los-from-blob " + NpcLineOfSight.hasLosFromNpc(wv, npc, mine)
					+ " los-any-tile " + NpcLineOfSight.hasLosAnyTile(wv, npc, mine)
					+ " los-from-sw " + NpcLineOfSight.hasLosFromSouthWest(wv, npc, mine)
					+ " los-to-sw " + NpcLineOfSight.hasLosToSouthWest(wv, npc, mine)
					+ " dist-sw " + npc.getWorldLocation().distanceTo2D(mine)
					+ " dist " + npc.getWorldArea().distanceTo(mine) + " counter "
					+ (info == null ? 0 : info.ticks) + (info != null && info.awaitingAttack ? " (from los)" : "")
					+ " at " + npc.getWorldLocation();
			}
			else if (name.equals("jal-mejjak") || name.equals("yt-hurkot"))
			{
				state = "interacting " + (npc.getInteracting() == null ? null
					: npc.getInteracting() == me ? "me" : npc.getInteracting().getName()) + " anim " + npc.getAnimation();
			}
			else
			{
				continue;
			}
			if (!state.equals(lastState.put(npc, state)))
			{
				log.info("[IN t{}] {} idx {} {}", tick(), npc.getName(), npc.getIndex(), state);
			}
		}
	}

	void onProjectile(Projectile p)
	{
		if (!inInferno() || !seenProjectiles.add(p))
		{
			return;
		}
		Actor src = p.getSourceActor();
		if (p.getId() != 660 && !(src instanceof NPC && tracked((NPC) src)))
		{
			return;
		}
		Actor dst = p.getTargetActor();
		log.info("[IN t{}] projectile {} from {} to {} cycles {} (~{} ticks)", tick(), p.getId(),
			src == null ? p.getSourcePoint() : src.getName() + (src instanceof NPC ? " idx " + ((NPC) src).getIndex() : ""),
			dst == null ? p.getTargetPoint() : dst == client.getLocalPlayer() ? "me" : dst.getName(),
			p.getRemainingCycles(), p.getRemainingCycles() / 30.0);
	}

	void onHitsplat(Actor actor, int amount, int type)
	{
		if (!inInferno())
		{
			return;
		}
		if (actor == client.getLocalPlayer())
		{
			log.info("[IN t{}] hit on me {} type {} prayer {}", tick(), amount, type, prayer());
		}

	}

	/** Game messages, for the wave number ("Wave: 67"). */
	void onGameMessage(String message)
	{
		if (inInferno())
		{
			log.info("[IN t{}] message {}", tick(), message);
		}
	}

	void onGraphicsObject(int id, WorldPoint at)
	{
		if (!inInferno())
		{
			return;
		}
		// No longer logged
	}
}
