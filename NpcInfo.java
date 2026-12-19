package net.runelite.client.plugins.inferno;

import java.awt.Color;
import net.runelite.api.NPC;

/** A live tick counter on one NPC. */
class NpcInfo
{
	final NPC npc;
	int ticks;
	Color color;
	// What a flinch on the counter's last tick restarts it to (the NPC's attack cycle)
	int attackTicks;
	Color attackColor;
	// Started from line of sight rather than a seen attack animation (blobs)
	boolean awaitingAttack;
	// When the count runs out it starts again from this (Jad's cooldown to his next hit), 0 = it ends
	int cycle;

	NpcInfo(NPC npc, int ticks, Color color)
	{
		this.npc = npc;
		this.ticks = ticks;
		this.color = color;
		this.attackTicks = ticks;
		this.attackColor = color;
	}
}
