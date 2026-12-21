package net.runelite.client.plugins.inferno;

import net.runelite.api.NPC;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldArea;
import net.runelite.api.coords.WorldPoint;

/** Range and line-of-sight checks from an NPC to a target tile. */
final class NpcLineOfSight {
    private NpcLineOfSight() {
    }

    /**
     * Single line from the target to the NPC tile closest to it. RuneLite's multi-tile
     * hasLineOfSightTo (since Aug 2024) passes if ANY edge tile of the NPC can see the target,
     * which is more lenient than large NPCs are in game and reports LOS around pillar corners.
     * This matches the pre-2024 check the OpenOSRS Inferno plugin was built against.
     */
    static boolean hasLos(WorldView worldView, NPC npc, WorldPoint target) {
        return hasLos(worldView, npc.getWorldArea(), target);
    }

    /** The same, from the NPC's tiles at some other time (e.g. last tick). */
    static boolean hasLos(WorldView worldView, WorldArea npcArea, WorldPoint target) {
        if (target == null || npcArea == null || npcArea.getPlane() != target.getPlane()) {
            return false;
        }
        if (npcArea.contains(target)) {
            return true;
        }

        int closestX = clamp(target.getX(), npcArea.getX(), npcArea.getX() + npcArea.getWidth() - 1);
        int closestY = clamp(target.getY(), npcArea.getY(), npcArea.getY() + npcArea.getHeight() - 1);
        WorldPoint closest = new WorldPoint(closestX, closestY, npcArea.getPlane());
        return target.toWorldArea().hasLineOfSightTo(worldView, closest.toWorldArea());
    }

    /** Temporary, for the logger: the same line drawn the other way, from the NPC's closest tile to the target. */
    static boolean hasLosFromNpc(WorldView worldView, NPC npc, WorldPoint target) {
        WorldArea npcArea = npc.getWorldArea();
        if (target == null || npcArea == null || npcArea.getPlane() != target.getPlane()) {
            return false;
        }
        if (npcArea.contains(target)) {
            return true;
        }
        int closestX = clamp(target.getX(), npcArea.getX(), npcArea.getX() + npcArea.getWidth() - 1);
        int closestY = clamp(target.getY(), npcArea.getY(), npcArea.getY() + npcArea.getHeight() - 1);
        WorldPoint closest = new WorldPoint(closestX, closestY, npcArea.getPlane());
        return closest.toWorldArea().hasLineOfSightTo(worldView, target.toWorldArea());
    }

    /** Temporary, for the logger: from the NPC's south-west tile to the target. */
    static boolean hasLosFromSouthWest(WorldView worldView, NPC npc, WorldPoint target) {
        WorldPoint sw = npc.getWorldLocation();
        return target != null && sw != null && sw.getPlane() == target.getPlane()
            && (sw.equals(target) || sw.toWorldArea().hasLineOfSightTo(worldView, target.toWorldArea()));
    }

    /** Temporary, for the logger: from the target to the NPC's south-west tile. */
    static boolean hasLosToSouthWest(WorldView worldView, NPC npc, WorldPoint target) {
        WorldPoint sw = npc.getWorldLocation();
        return target != null && sw != null && sw.getPlane() == target.getPlane()
            && (sw.equals(target) || target.toWorldArea().hasLineOfSightTo(worldView, sw.toWorldArea()));
    }

    /** Temporary, for the logger: RuneLite's check from the whole NPC (passes if any of its tiles can see). */
    static boolean hasLosAnyTile(WorldView worldView, NPC npc, WorldPoint target) {
        WorldArea npcArea = npc.getWorldArea();
        return target != null && npcArea != null && npcArea.hasLineOfSightTo(worldView, target.toWorldArea());
    }

    static boolean inRange(NPC npc, WorldPoint target, int range) {
        return inRange(npc.getWorldArea(), target, range);
    }

    static boolean inRange(WorldArea npcArea, WorldPoint target, int range) {
        return target != null && npcArea != null && npcArea.distanceTo(target) <= range;
    }

    static boolean canAttack(WorldView worldView, NPC npc, WorldPoint target, int range) {
        return inRange(npc, target, range) && hasLos(worldView, npc, target);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
