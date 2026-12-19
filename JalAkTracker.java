package net.runelite.client.plugins.inferno;

import java.awt.Color;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.HeadIcon;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;

/**
 * Inferno blob (Jal-Ak) handling for the tick counter: line-of-sight cycle starts and
 * prayer detection colouring. Flinch resets are handled in InfernoPlugin.
 * Moved here from [J] Boss Ticks.
 */
class JalAkTracker {
    static final String NAME = "Jal-Ak";

    // Max distance (tiles) at which a Jal-Ak attacks / reads your prayer.
    private static final int RANGE = 15;
    // Ticks until attack when a blob gains LOS without animating (it reads your prayer first).
    private static final int LOS_PREV_TILE_TICKS = 3;
    private static final int LOS_NOW_TICKS = 4;
    private static final int DETECTION_TICK = 3;
    // Magic/ranged attack cycle (6 ticks + the 1 tick the GameTick decrement eats), used when an
    // LOS-started counter is reset by a block.
    private static final int ATTACK_TICKS = InfernoPlugin.JAL_AK_ATTACK_TICKS + 1;
    private static final Color UNKNOWN_COLOR = Color.WHITE;

    private final Client client;
    private final InfernoConfig config;
    private final Map<NPC, NpcInfo> npcInfos;

    // Whether each Jal-Ak could attack the player at the end of the previous tick.
    private final Map<NPC, Boolean> couldAttack = new HashMap<>();
    // Jal-Aks that spawned since the last tick; on their first tick they can't use the 3-tick start.
    private final Set<NPC> justSpawned = new HashSet<>();
    private WorldPoint lastPlayerLocation;
    // Per-tick state, set in startTick().
    private Player localPlayer;
    private WorldPoint playerLocation;
    private boolean losAvailable;

    JalAkTracker(Client client, InfernoConfig config, Map<NPC, NpcInfo> npcInfos) {
        this.client = client;
        this.config = config;
        this.npcInfos = npcInfos;
    }

    static boolean isJalAk(NPC npc) {
        return NAME.equalsIgnoreCase(npc.getName());
    }

    void reset() {
        couldAttack.clear();
        justSpawned.clear();
        lastPlayerLocation = null;
    }

    /**
     * Called each game tick after counters are decremented, so a counter started here shows
     * its full value this tick and a 3-tick start gets coloured in the same tick.
     */
    void startTick() {
        localPlayer = client.getLocalPlayer();
        playerLocation = localPlayer != null ? localPlayer.getWorldLocation() : null;
        WorldView worldView = client.getTopLevelWorldView();
        losAvailable = playerLocation != null && worldView != null;

        if (losAvailable) {
            updateLineOfSight(worldView);
        }
    }

    /** Called for each live counter; colours a Jal-Ak's counter on its prayer detection tick. */
    void onCounterTick(NpcInfo info) {
        if (info.ticks != DETECTION_TICK || !isJalAk(info.npc)) {
            return;
        }
        if (losAvailable && !inRange(info.npc, playerLocation)) {
            return;
        }

        HeadIcon overhead = localPlayer != null ? localPlayer.getOverheadIcon() : null;
        // It uses the style you aren't praying against
        if (overhead == HeadIcon.MAGIC) {
            info.color = config.rangedColor();
        } else if (overhead == HeadIcon.RANGED) {
            info.color = config.magicColor();
        } else if (overhead == HeadIcon.MELEE) {
            // Praying melee gives the blob no style to dodge, so its attack style is unknown.
            info.color = UNKNOWN_COLOR;
        }
    }

    void endTick() {
        lastPlayerLocation = playerLocation;
    }

    void onNpcSpawned(NPC npc) {
        if (isJalAk(npc)) {
            justSpawned.add(npc);
            couldAttack.remove(npc);
        }
    }

    void onNpcDespawned(NPC npc) {
        couldAttack.remove(npc);
        justSpawned.remove(npc);
    }

    /**
     * Blobs don't always animate before an attack cycle. Ported from the OpenOSRS Inferno plugin:
     * if an idle blob could see the tile you were on last tick, its cycle has already started (3 ticks);
     * if it can see you now but couldn't last tick (you stepped out of a safespot), it's reading your
     * prayer and attacks in 4.
     *
     * Two additions over the original: an LOS-started counter is cancelled if you get out of range or
     * LOS before the blob checks your prayer, and an idle blob that can reach you always gets a counter,
     * so a counter that ran out without an attack can't leave the next real attack without a countdown.
     */
    private void updateLineOfSight(WorldView worldView) {
        for (NPC npc : worldView.npcs()) {
            if (npc == null || InfernoPlugin.reallyDead(npc) || !isJalAk(npc)) {
                continue;
            }

            // A blob that just spawned didn't exist last tick, so it can't have seen your previous tile.
            boolean activeLastTick = !justSpawned.remove(npc);

            boolean canAttackNow = canAttack(worldView, npc, playerLocation);
            boolean couldAttackLastTick = couldAttack.getOrDefault(npc, false);
            couldAttack.put(npc, canAttackNow);

            NpcInfo info = npcInfos.get(npc);

            // You got out of range or LOS before the blob checked your prayer: it won't attack, so drop
            // the counter. After the check it attacks regardless, so the counter is kept.
            // Any counter, whether started by an attack or by line of sight
            if (info != null && info.ticks > DETECTION_TICK && !canAttackNow) {
                npcInfos.remove(npc);
                info = null;
            }

            boolean idle = info == null || info.ticks <= 0;
            if (!idle) {
                continue;
            }

            int startTicks;
            if (!couldAttackLastTick && activeLastTick && lastPlayerLocation != null
                    && canAttack(worldView, npc, lastPlayerLocation)) {
                startTicks = LOS_PREV_TILE_TICKS;
            } else if (canAttackNow) {
                startTicks = LOS_NOW_TICKS;
            } else {
                continue;
            }

            NpcInfo started = new NpcInfo(npc, startTicks, UNKNOWN_COLOR);
            // If the blob blocks right before attacking, fall back to its normal magic/ranged cycle.
            // The style is still unknown at that point, so keep the counter white.
            started.attackTicks = ATTACK_TICKS;
            started.attackColor = UNKNOWN_COLOR;
            started.awaitingAttack = true;
            npcInfos.put(npc, started);
        }
    }

    private static boolean inRange(NPC npc, WorldPoint target) {
        return NpcLineOfSight.inRange(npc, target, RANGE);
    }

    private static boolean canAttack(WorldView worldView, NPC npc, WorldPoint target) {
        return NpcLineOfSight.canAttack(worldView, npc, target, RANGE);
    }
}
