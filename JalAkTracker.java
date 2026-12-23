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
import net.runelite.api.coords.WorldArea;
import net.runelite.api.coords.WorldPoint;

/**
 * Inferno blob (Jal-Ak) handling for the tick counter. Moved here from [J] Boss Ticks.
 *
 * How a blob attacks (from the logs: 9 sets of runs, 379 blobs, ~1000 attacks):
 * - It reads your prayer 3 ticks before it animates and attacks with the style you aren't praying.
 *   Earliest read: 3 ticks after its last attack, or the tick after it spawns. If it can't reach you
 *   then, it reads on the first later tick it can.
 * - NPCs take their turn before players each tick, so it sees where you stood last tick: the read
 *   checks range and line of sight from where the blob is now to where you were last tick. It can't read
 *   while you're standing underneath it.
 * - On its attack tick it attacks only if you were within range at the end of the tick before (line of
 *   sight doesn't matter); otherwise it walks, and can read again 3 ticks later.
 * - A flinch can hide the attack animation; the cycle carries on as normal, and so does the counter.
 * The counter: 6, 5, 4 after an attack (white: style not known yet), then on the read tick it's kept
 * and coloured by your prayer, or dropped until the blob can read, when it comes back at 3.
 */
class JalAkTracker {
    static final String NAME = "Jal-Ak";

    // Max distance (tiles) at which a Jal-Ak attacks / reads your prayer.
    private static final int RANGE = 15;
    // The counter shows this on the tick it reads your prayer; it animates when the counter would hit 0.
    private static final int DETECTION_TICK = 3;
    // A blob that can reach you on the tick it spawns reads the next tick.
    private static final int SPAWN_TICKS = DETECTION_TICK + 1;
    // Magic/ranged attack cycle (6 ticks + the 1 tick the GameTick decrement eats), used when an
    // LOS-started counter is reset by a block.
    private static final int ATTACK_TICKS = InfernoPlugin.JAL_AK_ATTACK_TICKS + 1;
    private static final Color UNKNOWN_COLOR = Color.WHITE;

    private final Client client;
    private final InfernoConfig config;
    private final Map<NPC, NpcInfo> npcInfos;

    // Jal-Aks that spawned since the last tick, and the tick each one was first seen on.
    private final Set<NPC> justSpawned = new HashSet<>();
    private final Map<NPC, Integer> spawnTick = new HashMap<>();
    // Blobs with no counter can't read before this tick.
    private final Map<NPC, Integer> earliestRead = new HashMap<>();
    // For the logger: whether each blob could read your prayer this tick, and why.
    final Map<NPC, String> readCheck = new HashMap<>();
    private WorldPoint lastPlayerLocation;
    // Per-tick state, set in startTick().
    private Player localPlayer;
    private WorldPoint playerLocation;

    JalAkTracker(Client client, InfernoConfig config, Map<NPC, NpcInfo> npcInfos) {
        this.client = client;
        this.config = config;
        this.npcInfos = npcInfos;
    }

    static boolean isJalAk(NPC npc) {
        return NAME.equalsIgnoreCase(npc.getName());
    }

    void reset() {
        justSpawned.clear();
        spawnTick.clear();
        earliestRead.clear();
        readCheck.clear();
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
        if (playerLocation != null && worldView != null) {
            updateReads(worldView);
        }
    }

    /** Called for each live counter; colours a Jal-Ak's counter on its prayer detection tick. */
    void onCounterTick(NpcInfo info) {
        if (info.ticks != DETECTION_TICK || !isJalAk(info.npc)) {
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
            earliestRead.remove(npc);
        }
    }

    void onNpcDespawned(NPC npc) {
        justSpawned.remove(npc);
        spawnTick.remove(npc);
        earliestRead.remove(npc);
        readCheck.remove(npc);
    }

    private void updateReads(WorldView worldView) {
        int now = client.getTickCount();
        for (NPC npc : worldView.npcs()) {
            if (npc == null || InfernoPlugin.reallyDead(npc) || !isJalAk(npc)) {
                continue;
            }

            if (justSpawned.remove(npc)) {
                spawnTick.put(npc, now);
            }
            Integer spawned = spawnTick.get(npc);
            boolean canRead = canRead(worldView, npc);

            NpcInfo info = npcInfos.get(npc);
            if (info != null && info.ticks <= 0) {
                // Ran out with no attack seen: it was within range, so it did attack, with a flinch covering the
                // animation. On to its next cycle
                info.ticks = InfernoPlugin.JAL_AK_ATTACK_TICKS;
                info.color = UNKNOWN_COLOR;
                info.awaitingAttack = false;
                continue;
            }
            if (info != null) {
                if (info.ticks == 1 && playerLocation != null
                    && npc.getWorldArea().distanceTo(playerLocation) > RANGE) {
                    // More than 15 tiles away at the end of the tick before it would attack: it walks instead.
                    // Its cycle carries on: it can read 3 ticks after the attack it skipped
                    npcInfos.remove(npc);
                    earliestRead.put(npc, now + 1 + DETECTION_TICK);
                    continue;
                }
                if (info.ticks == DETECTION_TICK && !canRead) {
                    // Can't reach you on its read tick: no attack until it can
                    npcInfos.remove(npc);
                    earliestRead.put(npc, now + 1);
                }
                continue;
            }

            if (spawned != null && spawned == now) {
                // Reads next tick if it can still reach you then (checked when the counter hits 3)
                if (NpcLineOfSight.canAttack(worldView, npc, playerLocation, RANGE)) {
                    start(npc, SPAWN_TICKS);
                }
                continue;
            }

            if (canRead && now >= earliestRead.getOrDefault(npc, Integer.MIN_VALUE)) {
                // Reads your prayer now: attacks in 3
                start(npc, DETECTION_TICK);
            }
        }
    }

    private void start(NPC npc, int ticks) {
        NpcInfo started = new NpcInfo(npc, ticks, UNKNOWN_COLOR);
        // If the blob blocks right before attacking, fall back to its normal magic/ranged cycle.
        // The style is still unknown at that point, so keep the counter white.
        started.attackTicks = ATTACK_TICKS;
        started.attackColor = UNKNOWN_COLOR;
        started.awaitingAttack = true;
        npcInfos.put(npc, started);
        earliestRead.remove(npc);
    }

    /**
     * Whether the blob can read your prayer this tick: within range and line of sight, from where it is now
     * to where you stood last tick, and not with you underneath it.
     */
    private boolean canRead(WorldView worldView, NPC npc) {
        WorldArea area = npc.getWorldArea();
        WorldPoint seenAt = lastPlayerLocation != null ? lastPlayerLocation : playerLocation;
        boolean inRange = NpcLineOfSight.inRange(area, seenAt, RANGE);
        boolean los = NpcLineOfSight.hasLos(worldView, area, seenAt);
        boolean under = area.contains(seenAt);
        boolean canRead = inRange && los && !under;
        // Logged, to check the rule against more runs
        readCheck.put(npc, canRead + " (range " + inRange + " " + area.distanceTo(seenAt)
            + ", sight " + los + ")");
        return canRead;
    }
}
