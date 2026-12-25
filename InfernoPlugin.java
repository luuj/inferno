package net.runelite.client.plugins.inferno;

import com.google.inject.Provides;
import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.gameval.AnimationID;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;

@PluginDescriptor(
	name = "<html><font color=#b82584>[J] Inferno",
	description = "Tick counters for the Inferno's monsters, Jad and Zuk",
	tags = {"inferno", "tick", "counter", "zuk", "jad", "blob"},
	enabledByDefault = false
)
public class InfernoPlugin extends Plugin
{
	/** Jal-Ak magic/ranged attack speed. */
	static final int JAL_AK_ATTACK_TICKS = 6;

	private static final int ZUK_ATTACK = 7566;
	private static final int ZUK_TICKS = 10;
	private static final int ZUK_ENRAGED_TICKS = 7;
	private static final int JAD_HIT_DELAY = 3;
	private static final int JAD_CYCLE = 8;
	private static final int JAD_WAVE_68_CYCLE = 9;
	private static final int MELEER_ATTACK = 7597;
	private static final int MELEER_DIG = 7600;
	private static final int MELEER_RESURFACE = 7601;
	/** A meleer digs 50 ticks after the wave starts (4 of 4 in the logs, and the wiki). */
	private static final int MELEER_FIRST_DIG = 50;
	/** Combat with you resets its dig timer (to 40-60 ticks), but not in the wave's first 30 ticks. */
	private static final int MELEER_NO_RESET = 30;
	/** After a reset it digs 40-60 ticks later: counted to the earliest. */
	private static final int MELEER_RESET_DIG = 40;
	private static final java.util.regex.Pattern WAVE = java.util.regex.Pattern.compile("Wave: (\\d+)");

	private enum Style
	{
		MAGIC, RANGED, MELEE,
		// Decided later: a blob picks its next style when it reads your prayer
		UNKNOWN
	}

	/** One attack: the monster's name, its animation, its attack speed and what kind of attack it is. */
	private static final class Rule
	{
		private final String name;
		private final int ticks;
		private final Style style;

		private Rule(String name, int ticks, Style style)
		{
			this.name = name;
			this.ticks = ticks;
			this.style = style;
		}
	}

	/** Keyed by animation. Ticks are the attack speed; the counter shows that many, down to 1. */
	private static final Map<Integer, List<Rule>> RULES = new HashMap<>();

	private static void rule(String name, int animation, int ticks, Style style)
	{
		RULES.computeIfAbsent(animation, k -> new ArrayList<>()).add(new Rule(name, ticks, style));
	}

	static
	{
		rule("Jal-MejRah", 7578, 3, Style.RANGED);
		// 7581 is its magic attack, 7583 its ranged (302 of 302 in the logs: it uses the style you weren't
		// praying 3 ticks before). Its next style isn't known until its next read, so the counter stays
		// white until JalAkTracker colours it.
		rule("Jal-Ak", 7581, JAL_AK_ATTACK_TICKS, Style.UNKNOWN);
		rule("Jal-Ak", 7583, JAL_AK_ATTACK_TICKS, Style.UNKNOWN);
		rule("Jal-Ak", 7582, 9, Style.MELEE);
		rule("Jal-AkRek-Mej", 7581, 4, Style.MAGIC);
		rule("Jal-AkRek-Xil", 7583, 4, Style.RANGED);
		rule("Jal-AkRek-Ket", 7582, 4, Style.MELEE);
		rule("Jal-ImKot", 7597, 4, Style.MELEE);
		// After it digs and comes back up: 6 ticks once it's fully up, 9 from the resurface animation
		rule("Jal-ImKot", MELEER_RESURFACE, 9, Style.MELEE);
		rule("Jal-Xil", 7605, 4, Style.RANGED);
		rule("Jal-Xil", 7604, 4, Style.MELEE);
		rule("Jal-Zek", 7610, 4, Style.MAGIC);
		rule("Jal-Zek", 7612, 4, Style.MELEE);
		rule("Jal-Zek", 7611, 8, Style.MAGIC);
		// His ranged and magic hit you 3 ticks after the animation (1 on the hit); then the count
		// restarts (white) for his cooldown to the next hit: 8 ticks, 9 on wave 68 (all 3 Jads)
		rule("JalTok-Jad", 7593, JAD_HIT_DELAY, Style.RANGED);
		rule("JalTok-Jad", 7592, JAD_HIT_DELAY, Style.MAGIC);
		// After a melee his next attack is 4 ticks later
		rule("JalTok-Jad", 7590, 4, Style.MELEE);
		// Every 10 ticks, 7 once enraged (see zukTicks)
		rule("TzKal-Zuk", ZUK_ATTACK, ZUK_TICKS, Style.MAGIC);
	}

	/**
	 * A flinch can replace the attack animation, so the attack is never seen. Keyed by flinch
	 * animation: the monster, the attack whose counter a first-attack flinch starts (-1 for none)
	 * and the range it attacks from.
	 */
	private static final Map<Integer, Flinch> FLINCHES = Map.of(
		// Idle blobs are handled by line of sight in JalAkTracker, so no first-attack start here
		AnimationID.JALAK_DEFEND, new Flinch("Jal-Ak", -1, 0),
		// Bats attack as soon as they reach you, so a flinch in range can hide their first attack.
		// Range 4 is from the OpenOSRS Inferno plugin
		AnimationID.JALMEJRAH_DEFEND, new Flinch("Jal-MejRah", AnimationID.JALMEJRAH_ATTACK, 4)
	);
	/** A flinch this close to the end of a counter is treated as covering an attack. */
	private static final int FLINCH_ATTACK_WINDOW_TICKS = 1;

	private static final class Flinch
	{
		private final String name;
		private final int attackAnimation;
		private final int range;

		private Flinch(String name, int attackAnimation, int range)
		{
			this.name = name;
			this.attackAnimation = attackAnimation;
			this.range = range;
		}
	}

	@Inject
	private Client client;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private InfernoOverlay overlay;

	@Inject
	private WaveTimerOverlay waveTimerOverlay;

	@Inject
	private HotkeyReminderOverlay hotkeyReminderOverlay;

	@Inject
	private HpOverlay hpOverlay;

	@Inject
	private SetMarkerOverlay setMarkerOverlay;

	@Inject
	private ItemManager itemManager;

	/** Equip clicks the game hasn't confirmed yet. */
	GearPrediction gearPrediction;
	/** What the AHK's 5, 6 and t should click, for the markers and the reminder. */
	HotkeyPlan hotkeyPlan;

	@Inject
	private InfernoConfig config;

	final Map<NPC, NpcInfo> npcInfos = new HashMap<>();
	/** Each meleer's spawn tick. */
	private final Map<NPC, Integer> meleerSpawns = new HashMap<>();
	/** Tick each meleer digs at: exact for the first dig, the earliest possible after a reset. */
	final Map<NPC, Integer> meleerDigs = new HashMap<>();
	/** Meleers whose dig tick is the earliest possible (after a reset), not exact. */
	final java.util.Set<NPC> meleerDigEarliest = new java.util.HashSet<>();
	/** Each meleer's last attack on you: the dig timer is hidden while it's hitting you. */
	private final Map<NPC, Integer> meleerLastAttack = new HashMap<>();
	/** Its attack speed, +1 so it stays hidden from one hit to the next. */
	private static final int MELEER_HITTING_TICKS = 5;

	/**
	 * Zuk's healers (Jal-MejJak) don't target anyone, so they're read from their projectiles (660):
	 * at Zuk while healing, at the ground around you once tagged. false = healing, true = tagged.
	 */
	final Map<NPC, Boolean> zukHealers = new HashMap<>();
	/** Every healer around: a Jad's (Yt-HurKot) and Zuk's (Jal-MejJak), for the highlights. */
	final java.util.Set<NPC> healers = new java.util.HashSet<>();
	private static final int ZUK_HEALER_PROJECTILE = 660;

	private int wave;
	private boolean zukEnraged;
	/** When the next wave spawns: 6 ticks after "Wave completed!" (67 of 67 in the logs), or -1. */
	private int nextWaveTick = -1;
	private static final int WAVE_GAP_TICKS = 6;
	/** After this wave the gap into Zuk is longer (22 ticks), so no timer. */
	private static final int LAST_WAVE_BEFORE_ZUK = 68;

	private static final int FIRST_MAGER_WAVE = 35;
	private static final int LAST_MAGER_WAVE = 66;
	/** The tick the current wave started. */
	private int waveTick;

	private static final int INFERNO_REGION = 9043;
	/** Mor Ul Rek, the city around the Inferno's entrance and its bank. */
	private static final java.util.Set<Integer> CITY_REGIONS = java.util.Set.of(9807, 9808, 10063, 10064);
	/** The map region you're in, or -1. */
	private int region = -1;

	private JalAkTracker jalAk;

	@Provides
	InfernoConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(InfernoConfig.class);
	}

	@Override
	protected void startUp()
	{
		jalAk = new JalAkTracker(client, config, npcInfos);
		reset();
		overlayManager.add(overlay);
		overlayManager.add(waveTimerOverlay);
		overlayManager.add(hotkeyReminderOverlay);
		overlayManager.add(setMarkerOverlay);
		overlayManager.add(hpOverlay);
		gearPrediction = new GearPrediction(client, itemManager);
		hotkeyPlan = new HotkeyPlan(client, itemManager, gearPrediction);
	}

	@Override
	protected void shutDown()
	{
		reset();
		overlayManager.remove(overlay);
		overlayManager.remove(waveTimerOverlay);
		overlayManager.remove(hotkeyReminderOverlay);
		overlayManager.remove(setMarkerOverlay);
		overlayManager.remove(hpOverlay);
		gearPrediction = null;
		hotkeyPlan = null;
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		if (gearPrediction == null)
		{
			return;
		}
		int itemId = event.getItemId();
		if (itemId <= 0 && event.getWidget() != null)
		{
			itemId = event.getWidget().getItemId();
		}
		// The inventory slot clicked: the item widget's index among the inventory's children
		int slot = event.getWidget() != null ? event.getWidget().getIndex() : -1;
		// Before the prediction: the hotkey check uses the markers as they were when you clicked
		if (hotkeyPlan != null)
		{
			hotkeyPlan.onEquipClick(event.getMenuOption(), slot);
		}
		gearPrediction.onEquipClick(event.getMenuOption(), itemId, slot);
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		// Once a frame, so the markers and reminder always match what's on screen
		if (hotkeyPlan != null && markersActive() && (config.hotkeyMarkers() || config.hotkeyReminder()))
		{
			hotkeyPlan.update();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		// Worn equipment or inventory: the game has handled the clicks from before this tick
		if ((event.getContainerId() == 94 || event.getContainerId() == 93) && gearPrediction != null)
		{
			gearPrediction.onContainerChanged();
		}
	}

	/** Whether you're in the Inferno (worked out once a tick). */
	boolean inInferno()
	{
		return region == INFERNO_REGION;
	}

	/** Whether the AHK's hotkey markers show: in the Inferno, or in the city outside it (to gear up at the bank). */
	boolean markersActive()
	{
		return inInferno() || CITY_REGIONS.contains(region);
	}

	/** The map region you're in (through the instance, for the Inferno), or -1. */
	private int currentRegion()
	{
		Player me = client.getLocalPlayer();
		if (me == null || me.getLocalLocation() == null)
		{
			return -1;
		}
		WorldPoint wp = WorldPoint.fromLocalInstance(client, me.getLocalLocation());
		return wp == null ? -1 : wp.getRegionID();
	}

	private void reset()
	{
		npcInfos.clear();
		meleerSpawns.clear();
		zukHealers.clear();
		healers.clear();
		meleerDigs.clear();
		meleerDigEarliest.clear();
		meleerLastAttack.clear();
		wave = 0;
		zukEnraged = false;
		nextWaveTick = -1;
		region = -1;
		jalAk.reset();
		hpOverlay.reset();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		// Not on LOADING: that fires on scene reloads inside the instance too
		GameState state = event.getGameState();
		if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING || state == GameState.CONNECTION_LOST)
		{
			reset();
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		region = currentRegion();
		hpOverlay.onGameTick();
		for (NpcInfo info : npcInfos.values())
		{
			info.ticks--;
		}

		jalAk.startTick();

		Iterator<NpcInfo> it = npcInfos.values().iterator();
		while (it.hasNext())
		{
			NpcInfo info = it.next();
			jalAk.onCounterTick(info);
			if (info.ticks <= 0 && info.cycle > 0 && !reallyDead(info.npc))
			{
				// Jad: his hit just landed; count his cooldown to the next one (white: style not known yet)
				info.ticks = info.cycle;
				info.color = java.awt.Color.WHITE;
			}
			else if (info.ticks <= 0 || reallyDead(info.npc))
			{
				it.remove();
			}
		}

		jalAk.endTick();
	}

	@Subscribe
	public void onAnimationChanged(AnimationChanged event)
	{
		Actor actor = event.getActor();
		if (!(actor instanceof NPC))
		{
			return;
		}

		NPC npc = (NPC) actor;
		int animation = npc.getAnimation();
		Flinch flinch = FLINCHES.get(animation);
		if (flinch != null && flinch.name.equalsIgnoreCase(npc.getName()) && handleFlinch(npc, flinch))
		{
			return;
		}

		if ("Jal-ImKot".equalsIgnoreCase(npc.getName()))
		{
			Integer spawn = meleerSpawns.get(npc);
			int now = client.getTickCount();
			if (animation == MELEER_ATTACK)
			{
				meleerLastAttack.put(npc, now);
			}
			if (animation == MELEER_DIG)
			{
				// Underground: nothing to count until it's back up
				meleerDigs.remove(npc);
			}
			else if (animation == MELEER_RESURFACE
				|| (animation == MELEER_ATTACK && spawn != null && now - spawn >= MELEER_NO_RESET))
			{
				// Back up, or it hit you after the wave's first 30 ticks: its timer resets to 40-60 ticks.
				// (Hits in the first 30 don't reset it: a meleer that hit you 23 and 30 ticks in still dug at 50)
				meleerDigs.put(npc, now + MELEER_RESET_DIG);
				meleerDigEarliest.add(npc);
			}
		}

		Rule rule = findRule(animation, npc.getName());
		if (rule == null)
		{
			return;
		}

		// +1: the game tick right after this takes one off before it's drawn
		int ticks = attackTicks(rule, animation) + 1;
		Color color = color(rule.style);
		NpcInfo info = npcInfos.get(npc);
		if (info == null)
		{
			info = new NpcInfo(npc, ticks, color);
			npcInfos.put(npc, info);
		}
		info.ticks = ticks;
		info.color = color;
		info.attackTicks = ticks;
		info.attackColor = color;
		info.cycle = "JalTok-Jad".equalsIgnoreCase(rule.name) && rule.style != Style.MELEE
			? (wave == 68 ? JAD_WAVE_68_CYCLE : JAD_CYCLE) : 0;
	}

	/**
	 * A flinch can replace the attack animation, so the attack is never seen:
	 * - with a counter on its last tick, restart it for the attack cycle instead of letting it expire;
	 * - with no counter, if the monster can attack you right now, treat the flinch as its first attack.
	 */
	private boolean handleFlinch(NPC npc, Flinch flinch)
	{
		NpcInfo info = npcInfos.get(npc);
		if (info != null)
		{
			if (info.ticks > FLINCH_ATTACK_WINDOW_TICKS)
			{
				return false;
			}
			info.ticks = info.attackTicks;
			info.color = info.attackColor;
			return true;
		}

		if (flinch.attackAnimation < 0)
		{
			return false;
		}
		Rule rule = findRule(flinch.attackAnimation, flinch.name);
		Player player = client.getLocalPlayer();
		WorldView worldView = client.getTopLevelWorldView();
		if (rule == null || player == null || worldView == null
			|| !NpcLineOfSight.canAttack(worldView, npc, player.getWorldLocation(), flinch.range))
		{
			return false;
		}

		npcInfos.put(npc, new NpcInfo(npc, rule.ticks + 1, color(rule.style)));
		return true;
	}

	/** A rule's attack speed, adjusted for enrage (Zuk). */
	private int attackTicks(Rule rule, int animation)
	{
		if (animation == ZUK_ATTACK && zukEnraged)
		{
			return ZUK_ENRAGED_TICKS;
		}
		return rule.ticks;
	}

	/**
	 * Dead by the game's own health bar (0), not NPC.isDead(): plugins that hide a monster the moment
	 * your XP drop predicts its death set that flag, while your attack may still be in the air and it
	 * can keep attacking until it lands. The counter stays until the hit actually kills it.
	 */
	static boolean reallyDead(NPC npc)
	{
		return npc.getHealthRatio() == 0;
	}

	/**
	 * Whether a monster spawning now was brought back by a mager. The wave's own monsters all spawn on the tick of its "Wave" message,
	 * just after it (every one of 1000+ in the logs), so in the mager waves anything later is a revive. Not the last
	 * waves: Zuk's sets come later too, at full hp.
	 */
	private boolean isRevived()
	{
		return wave >= FIRST_MAGER_WAVE && wave <= LAST_MAGER_WAVE && client.getTickCount() > waveTick;
	}

	private static boolean isHealer(NPC npc)
	{
		return "Yt-HurKot".equalsIgnoreCase(npc.getName()) || "Jal-MejJak".equalsIgnoreCase(npc.getName());
	}

	/** Ticks until the next wave spawns (7..1, 1 on the tick it spawns), or 0. */
	int getNextWaveTicks()
	{
		return nextWaveTick < 0 ? 0 : Math.max(0, nextWaveTick - client.getTickCount() + 1);
	}

	/** Ticks until this meleer digs (1 on the tick it does; the earliest it can after a reset), or 0. */
	int getDigTicks(NPC npc)
	{
		Integer dig = meleerDigs.get(npc);
		Integer hit = meleerLastAttack.get(npc);
		if (dig == null || (hit != null && client.getTickCount() - hit <= MELEER_HITTING_TICKS))
		{
			// None, or it's hitting you
			return 0;
		}
		return Math.max(0, dig - client.getTickCount() + 1);
	}

	private static Rule findRule(int animation, String name)
	{
		List<Rule> rules = RULES.get(animation);
		if (rules == null || name == null)
		{
			return null;
		}
		for (Rule rule : rules)
		{
			if (rule.name.equalsIgnoreCase(name))
			{
				return rule;
			}
		}
		return null;
	}

	private Color color(Style style)
	{
		switch (style)
		{
			case RANGED:
				return config.rangedColor();
			case MELEE:
				return config.meleeColor();
			case UNKNOWN:
				return Color.WHITE;
			default:
				return config.magicColor();
		}
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		jalAk.onNpcSpawned(event.getNpc());
		hpOverlay.onSpawn(event.getNpc(), isRevived());
		if ("Jal-ImKot".equalsIgnoreCase(event.getNpc().getName()))
		{
			// Meleers spawn with their wave; the first dig is 50 ticks after
			meleerSpawns.put(event.getNpc(), client.getTickCount());
			meleerDigs.put(event.getNpc(), client.getTickCount() + MELEER_FIRST_DIG);
			meleerDigEarliest.remove(event.getNpc());
		}
		if (isHealer(event.getNpc()))
		{
			healers.add(event.getNpc());
		}
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned event)
	{
		npcInfos.remove(event.getNpc());
		healers.remove(event.getNpc());
		meleerSpawns.remove(event.getNpc());
		zukHealers.remove(event.getNpc());
		meleerDigs.remove(event.getNpc());
		meleerDigEarliest.remove(event.getNpc());
		meleerLastAttack.remove(event.getNpc());
		jalAk.onNpcDespawned(event.getNpc());
		hpOverlay.onDespawn(event.getNpc());
	}

	@Subscribe
	public void onProjectileMoved(net.runelite.api.events.ProjectileMoved event)
	{
		net.runelite.api.Projectile p = event.getProjectile();
		if (p.getId() == ZUK_HEALER_PROJECTILE && p.getSourcePoint() != null)
		{
			// Which healer: the one standing where it came from
			for (NPC npc : client.getTopLevelWorldView().npcs())
			{
				if (npc != null && "Jal-MejJak".equalsIgnoreCase(npc.getName())
					&& npc.getWorldLocation().equals(p.getSourcePoint()) && !Boolean.TRUE.equals(zukHealers.get(npc)))
				{
					net.runelite.api.Actor target = p.getTargetActor();
					zukHealers.put(npc, !(target != null && "TzKal-Zuk".equalsIgnoreCase(target.getName())));
				}
			}
		}
	}

	@Subscribe
	public void onHitsplatApplied(net.runelite.api.events.HitsplatApplied event)
	{
		if (event.getActor() instanceof NPC)
		{
			hpOverlay.onHitsplat((NPC) event.getActor(), event.getHitsplat().getHitsplatType(),
				event.getHitsplat().getAmount());
		}
		if (event.getActor() instanceof NPC && "Jal-MejJak".equalsIgnoreCase(event.getActor().getName())
			&& event.getHitsplat().isMine())
		{
			// You hit it: it turns on you
			zukHealers.put((NPC) event.getActor(), true);
		}
	}

	@Subscribe
	public void onChatMessage(net.runelite.api.events.ChatMessage event)
	{
		if (event.getType() != net.runelite.api.ChatMessageType.GAMEMESSAGE)
		{
			return;
		}
		String message = net.runelite.client.util.Text.removeTags(event.getMessage());
		java.util.regex.Matcher m = WAVE.matcher(message);
		if (m.find())
		{
			wave = Integer.parseInt(m.group(1));
			waveTick = client.getTickCount();
			zukEnraged = false;
		}
		else if (message.startsWith("Wave completed"))
		{
			nextWaveTick = wave == LAST_WAVE_BEFORE_ZUK ? -1 : client.getTickCount() + WAVE_GAP_TICKS;
		}
		else if (message.contains("TzKal-Zuk has become enraged"))
		{
			// His current attack comes 7 ticks after his last instead of 10, or on the next tick if that's
			// already past (3 of 3 in the logs); then every 7
			zukEnraged = true;
			for (NPC npc : client.getTopLevelWorldView().npcs())
			{
				if (npc != null && "TzKal-Zuk".equalsIgnoreCase(npc.getName()))
				{
					NpcInfo info = npcInfos.get(npc);
					// (On 1 he's attacking this very tick: leave it)
					int ticks = info == null ? 2 : info.ticks <= 1 ? info.ticks
						: Math.max(2, info.ticks - (ZUK_TICKS - ZUK_ENRAGED_TICKS));
					if (info == null)
					{
						info = new NpcInfo(npc, ticks, config.magicColor());
						npcInfos.put(npc, info);
					}
					info.ticks = ticks;
					info.attackTicks = ZUK_ENRAGED_TICKS + 1;
				}
			}
		}
	}
}
