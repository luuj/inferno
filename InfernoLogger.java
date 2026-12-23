package net.runelite.client.plugins.inferno;

import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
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
 * Temporary logger: [IN t<tick>] lines in client.log, now only for the big blob (Jal-Ak): its spawns,
 * animations, counter and whether it can read your prayer each tick, and projectiles, plus your prayer.
 */
@Slf4j
class InfernoLogger
{
	private static final int BLOB_RANGE = 15;

	private final Client client;
	private final Map<NPC, NpcInfo> npcInfos;

	private final Map<NPC, String> lastState = new WeakHashMap<>();
	private final Map<NPC, Integer> lastAttack = new WeakHashMap<>();
	private final Set<Projectile> seenProjectiles = java.util.Collections.newSetFromMap(new WeakHashMap<>());
	private HeadIcon lastPrayer;

	private final Map<NPC, String> blobReads;
	private final BooleanSupplier inInferno;

	InfernoLogger(Client client, Map<NPC, NpcInfo> npcInfos, Map<NPC, String> blobReads, BooleanSupplier inInferno)
	{
		this.client = client;
		this.npcInfos = npcInfos;
		this.blobReads = blobReads;
		this.inInferno = inInferno;
	}

	/** Only the big blob is logged. */
	private static boolean tracked(NPC npc)
	{
		return "Jal-Ak".equalsIgnoreCase(npc.getName());
	}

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
		if (!inInferno.getAsBoolean())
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
		for (NPC npc : wv.npcs())
		{
			if (npc == null || !tracked(npc))
			{
				continue;
			}
			boolean los = NpcLineOfSight.canAttack(wv, npc, mine, BLOB_RANGE);
			NpcInfo info = npcInfos.get(npc);
			String state = "can-attack " + los
				+ " dist " + npc.getWorldArea().distanceTo(mine) + " counter "
				+ (info == null ? 0 : info.ticks) + (info != null && info.awaitingAttack ? " (from los)" : "")
				+ " at " + npc.getWorldLocation() + " me " + mine
				// Whether it's targeting you, and its idle/walk pose: to tell a blob walking to attack
				// you from one just repositioning
				+ " target " + (npc.getInteracting() == null ? null : npc.getInteracting() == me ? "me" : npc.getInteracting().getName())
				+ " pose " + npc.getPoseAnimation()
				+ " read " + blobReads.get(npc);
			if (!state.equals(lastState.put(npc, state)))
			{
				log.info("[IN t{}] {} idx {} {}", tick(), npc.getName(), npc.getIndex(), state);
			}
		}
	}

	void onProjectile(Projectile p)
	{
		if (!inInferno.getAsBoolean() || !seenProjectiles.add(p))
		{
			return;
		}
		Actor src = p.getSourceActor();
		if (!(src instanceof NPC && tracked((NPC) src)))
		{
			return;
		}
		Actor dst = p.getTargetActor();
		log.info("[IN t{}] projectile {} from {} to {} cycles {} (~{} ticks)", tick(), p.getId(),
			src == null ? p.getSourcePoint() : src.getName() + (src instanceof NPC ? " idx " + ((NPC) src).getIndex() : ""),
			dst == null ? p.getTargetPoint() : dst == client.getLocalPlayer() ? "me" : dst.getName(),
			p.getRemainingCycles(), p.getRemainingCycles() / 30.0);
	}
}
