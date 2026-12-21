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
 * How a blob attacks (from the logs: 3 runs, ~330 attacks):
 * - It reads your prayer 3 ticks before it animates and attacks with the style you aren't praying
 *   (302 of 302 attacks). Earliest read: 3 ticks after its last attack, or the tick after it spawns.
 * - If it can't reach you at that read, it reads on the first later tick it can, and animates 3 after.
 *   Whether you're out of reach during the 3 ticks after its attack doesn't matter.
 * - The read checks range from where the blob stood last tick to where you are now (step out of range
 *   on the read tick and it skips, 7 of 7; a blob walking into range reads a tick later, 7 of 8), but
 *   line of sight from where the blob is now to where you were last tick (step out of sight on the read
 *   tick and it still attacks, 8 of 8; a blob walking into sight reads at once, 5 of 5).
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
    // A counter that ran out with no attack: the blob still went through its cycle (it was usually
    // hit as it attacked, or died), so it can't read again for 3 ticks.
    private static final int RAN_OUT_WAIT = 3;
    // Magic/ranged attack cycle (6 ticks + the 1 tick the GameTick decrement eats), used when an
    // LOS-started counter is reset by a block.
    private static final int ATTACK_TICKS = InfernoPlugin.JAL_AK_ATTACK_TICKS + 1;
    private static final Color UNKNOWN_COLOR = Color.WHITE;

    private final Client client;
    private final InfernoConfig config;
    private final Map<NPC, NpcInfo> npcInfos;

    // Each Jal-Ak's tiles last tick.
    private final Map<NPC, WorldArea> lastArea = new HashMap<>();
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
        lastArea.clear();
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
        WorldView worldView = client.getTopLevelWorldView();
        if (worldView == null) {
            return;
        }
        for (NPC npc : worldView.npcs()) {
            if (npc != null && isJalAk(npc)) {
                lastArea.put(npc, npc.getWorldArea());
            }
        }
    }

    void onNpcSpawned(NPC npc) {
        if (isJalAk(npc)) {
            justSpawned.add(npc);
            lastArea.remove(npc);
            earliestRead.remove(npc);
        }
    }

    void onNpcDespawned(NPC npc) {
        lastArea.remove(npc);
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
            boolean canRead = canRead(worldView, npc, spawned != null && spawned == now - 1);

            NpcInfo info = npcInfos.get(npc);
            if (info != null && info.ticks <= 0) {
                // Ran out with no attack seen: it went through its cycle anyway
                earliestRead.put(npc, now + RAN_OUT_WAIT);
                continue;
            }
            if (info != null) {
                if (info.ticks == 1 && playerLocation != null
                    && npc.getWorldArea().distanceTo(playerLocation) > RANGE) {
                    // More than 15 tiles away on the tick before it would attack: it doesn't (27 of 27; within
                    // 15 it attacks even without line of sight, 27 of 28). It goes through its cycle anyway,
                    // like a counter that ran out: the next attack was 6 ticks after the skipped one 5 of 6 times
                    npcInfos.remove(npc);
                    earliestRead.put(npc, now + 1 + RAN_OUT_WAIT);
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

            // A blob that couldn't reach you the tick after it spawned skips the next tick too: first able 2
            // ticks after spawning, it attacked 4 ticks later 13 times out of 21 (3 ticks later only 3 times)
            boolean secondTickAfterSpawn = spawned != null && spawned == now - 2;
            if (canRead && !secondTickAfterSpawn && now >= earliestRead.getOrDefault(npc, Integer.MIN_VALUE)) {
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
     * Whether the blob can read your prayer this tick: range from its tiles last tick to you now, line of
     * sight from its tiles now to where you stood last tick. The tick after it spawns, or when you both
     * moved this tick, range is from where it is now.
     */
    private boolean canRead(WorldView worldView, NPC npc, boolean firstTickAfterSpawn) {
        WorldArea now = npc.getWorldArea();
        WorldArea last = lastArea.get(npc);
        WorldPoint seenAt = lastPlayerLocation != null ? lastPlayerLocation : playerLocation;
        // When you and the blob both moved this tick, range is from where it is now (10 of 64 edge cases
        // wrong this way, against 14 of 64 from where it was)
        boolean blobMoved = last != null && (last.getX() != now.getX() || last.getY() != now.getY());
        boolean youMoved = !seenAt.equals(playerLocation);
        WorldArea rangeFrom = last == null || firstTickAfterSpawn || (blobMoved && youMoved) ? now : last;
        boolean inRange = NpcLineOfSight.inRange(rangeFrom, playerLocation, RANGE);
        boolean los = NpcLineOfSight.hasLos(worldView, now, seenAt);
        // Logged with the other mixes, to check the rule against more runs
        readCheck.put(npc, (inRange && los) + " (range " + inRange + " " + rangeFrom.distanceTo(playerLocation)
            + ", sight " + los + ", sight blob-last/you-now " + (last != null && NpcLineOfSight.hasLos(worldView, last, playerLocation))
            + ", range blob-now/you-last " + now.distanceTo(seenAt) + ")");
        return inRange && los;
    }
}
