package com.postiepete;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.inject.Provides;
import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.CollisionData;
import net.runelite.api.CollisionDataFlag;
import net.runelite.api.Constants;
import net.runelite.api.EnumComposition;
import net.runelite.api.EnumID;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.NpcChanged;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.events.PlayerDespawned;
import net.runelite.api.events.PlayerSpawned;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Text;
import net.runelite.http.api.loottracker.LootRecordType;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

@Slf4j
@PluginDescriptor(
	name = "Postie Pete",
	description = "Collects in-game events like drops and kills for tracking over time."
)
public class PostiePetePlugin extends Plugin
{
	/**
	 * Sent with every event as pluginVersion. Must match version in runelite-plugin.properties.
	 */
	static final String VERSION = "0.6.0";

	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	/**
	 * The error an endpoint answers with when it wants a newer version of the plugin.
	 */
	static final String OUTDATED_PLUGIN_ERROR = "outdated_plugin";

	// Responses are only read this far: enough for the outdated error, or an event echoed back with its popups
	private static final long MAX_RESPONSE_BODY_BYTES = 64 * 1024;

	/**
	 * Snapshots are state, not events, so they go to their own paths next to each endpoint URL.
	 */
	static final String SYNC_CLOGS_PATH = "sync/clogs";
	static final String SYNC_CAS_PATH = "sync/cas";

	// TEMPORARY: where personal best syncs go while they are tried out, instead of the endpoint URLs
	static final String PERSONAL_BEST_BACKFILL_URL = "http://localhost:3000/backfill";

	// The player's personal best sync progress, kept in their RuneLite profile
	private static final String PERSONAL_BEST_SYNC_KEY = "personalBestSyncProgress";

	// Matches boss kill duration messages, e.g. "Fight duration: <col=ff0000>1:23.40</col>. Personal best: 1:20.00"
	// or "Fight duration: <col=ff0000>1:19.80</col> (new personal best)". Same formats as RuneLite's chat commands plugin.
	// The personal best time can be coloured too.
	static final Pattern KILL_DURATION_PATTERN = Pattern.compile(
		"(?i)(?:(?:Fight |Lap |Challenge |Corrupted challenge )?duration:|Subdued in|(?<!total )completion time:"
			+ "|The Fractured Archive: Total completion time:) "
			+ "(?:<col=[0-9a-f]{6}>|@.+?@)(?<time>[0-9:]+(?:\\.[0-9]+)?)</col>(?:(?<newpb> \\(new personal best\\))"
			+ "|\\.? ?Personal best: (?:</col>)?(?:<col=[0-9a-f]{6}>|@.+?@)?(?<pb>[0-9:]+(?:\\.[0-9]+)?))?");

	// "CA_ID:648|Congratulations, you've completed a hard combat task: @ach_comp@Task Name (3 points).", tags removed.
	// The game puts the task id in front of the message and colours the task name with an @...@ code, which
	// Text.removeTags leaves in. Older messages came without either.
	static final Pattern COMBAT_ACHIEVEMENT_PATTERN = Pattern.compile(
		"(?:CA_ID:(?<id>\\d+)\\|)?Congratulations, you've completed an? (?<tier>\\w+) combat task: (?:@\\w+@)?(?<task>.+?)"
			+ "(?: \\(\\d+ points?\\))?\\.?");

	// "Wave 2 completed! Wave duration: @mes_hl_red@1:09.60</col>". The time is optional, so the wave is still
	// followed if its format changes.
	static final Pattern COLOSSEUM_WAVE_PATTERN = Pattern.compile(
		"Wave (?<wave>\\d+) completed!(?: Wave duration: (?:<col=[0-9a-f]{6}>|@.+?@)?(?<time>[0-9:]+(?:\\.[0-9]+)?))?");

	// "Delve level: 2 duration: @mes_hl_red@1:19.80</col>. Personal best: ..." (Doom of Mokhaiotl). Levels past 8
	// show the real level in brackets: "Delve level: 8+ (22) duration: 1:08.4. Personal best: 0:54.0" (seen in
	// game), also seen without the colon: "Delve level 8+ (21) duration: ...". The time is optional, like the
	// Colosseum's.
	static final Pattern DOOM_LEVEL_PATTERN = Pattern.compile(
		"Delve level:? (?<level>\\d+)\\+?(?: \\((?<deep>\\d+)\\))? duration:"
			+ "(?: (?:<col=[0-9a-f]{6}>|@.+?@)?(?<time>[0-9:]+(?:\\.[0-9]+)?))?");

	// "Delve level 1 - 8 duration: 11:35. Personal best: 9:38" (seen in game), sent after level 8's own duration:
	// a full Doom of Mokhaiotl run's time. Groups as KILL_DURATION_PATTERN's, for parseKillTime.
	static final Pattern DOOM_FULL_RUN_PATTERN = Pattern.compile(
		"Delve level 1 ?- ?8 duration: (?:<col=[0-9a-f]{6}>|@.+?@)?(?<time>[0-9:]+(?:\\.[0-9]+)?)(?:</col>)?"
			+ "(?:(?<newpb> \\(new personal best\\))"
			+ "|\\.? ?Personal best: (?:</col>)?(?:<col=[0-9a-f]{6}>|@.+?@)?(?<pb>[0-9:]+(?:\\.[0-9]+)?))?");

	// "<col=ef1020>Wave: 12</col>", tags removed: the start of a Fight Caves or Inferno wave
	static final Pattern TZHAAR_WAVE_PATTERN = Pattern.compile("Wave: (?<wave>\\d+)");

	// The map regions of the Fight Caves and the Inferno, where "Wave: N" messages are theirs
	private static final int FIGHT_CAVES_REGION = 9551;
	private static final int INFERNO_REGION = 9043;

	// The kill count message names that end a Fight Caves and an Inferno run
	private static final String FIGHT_CAVES_KILL = "TzTok-Jad";
	private static final String INFERNO_KILL = "TzKal-Zuk";

	// Regular rune pouch uses the first 3 slots, divine rune pouch uses all 4
	private static final int[] RUNE_POUCH_TYPE_VARBITS = {
		VarbitID.RUNE_POUCH_TYPE_1,
		VarbitID.RUNE_POUCH_TYPE_2,
		VarbitID.RUNE_POUCH_TYPE_3,
		VarbitID.RUNE_POUCH_TYPE_4
	};

	private static final int[] RUNE_POUCH_QUANTITY_VARBITS = {
		VarbitID.RUNE_POUCH_QUANTITY_1,
		VarbitID.RUNE_POUCH_QUANTITY_2,
		VarbitID.RUNE_POUCH_QUANTITY_3,
		VarbitID.RUNE_POUCH_QUANTITY_4
	};

	// Each raid's party slots, by chest name: non-zero while a player is in the slot. Read when the raid is
	// completed. RuneLite's chat commands plugin counts ToB and ToA team sizes the same way.
	private static final Map<String, int[]> RAID_PARTY_SLOTS = Map.of(
		RaidTeams.THEATRE_OF_BLOOD, new int[]{
			VarbitID.TOB_CLIENT_P0, VarbitID.TOB_CLIENT_P1, VarbitID.TOB_CLIENT_P2, VarbitID.TOB_CLIENT_P3,
			VarbitID.TOB_CLIENT_P4},
		RaidTeams.TOMBS_OF_AMASCUT, new int[]{
			VarbitID.TOA_CLIENT_P0, VarbitID.TOA_CLIENT_P1, VarbitID.TOA_CLIENT_P2, VarbitID.TOA_CLIENT_P3,
			VarbitID.TOA_CLIENT_P4, VarbitID.TOA_CLIENT_P5, VarbitID.TOA_CLIENT_P6, VarbitID.TOA_CLIENT_P7},
		FracturedArchive.LOOT_SOURCE, new int[]{
			VarbitID.TFA_CLIENT_P0, VarbitID.TFA_CLIENT_P1, VarbitID.TFA_CLIENT_P2, VarbitID.TFA_CLIENT_P3,
			VarbitID.TFA_CLIENT_P4, VarbitID.TFA_CLIENT_P5, VarbitID.TFA_CLIENT_P6, VarbitID.TFA_CLIENT_P7});

	// How often stale fight starts and nearby players are dropped
	private static final int PRUNE_INTERVAL_TICKS = 100;

	// NPC loot that comes some time after the kill count message instead of on its tick: the Maggot King's comes
	// when its eggs are taken, Yama's 6 ticks after the kill count (seen in game)
	private static final Set<String> LATE_NPC_LOOT = Set.of("Maggot King", "Yama");

	// Skilling bosses: the players around are a crowd, not a team, so no team size is sent
	private static final Set<String> NO_TEAM = Set.of("Wintertodt", "Tempoross", "Zalcano");

	// "Total duration: @mes_hl_red@2:03.00</col>", sent right after the delve level duration. Not the run's time
	// (it's not sent after level 8), only kept from being read as a kill time.
	private static final Pattern DOOM_TOTAL_DURATION_PATTERN = Pattern.compile(
		"Total duration: (?:<col=[0-9a-f]{6}>|@.+?@)(?<time>[0-9:]+(?:\\.[0-9]+)?)");

	// "Challenge complete: Bork. Duration: <col=ef1020>2:21.00</col>. Total: ...", tags removed (Fractured Archive)
	// Where a raid's completion time starts in its last room's message, in lower case
	private static final String COMPLETION_TIME = "completion time:";

	private static final Pattern TFA_BOSS_COMPLETE_PATTERN = Pattern.compile(
		"Challenge complete: (?<boss>.+?)\\. Duration: (?<time>[0-9:]+(?:\\.[0-9]+)?)");

	private static final String COLOSSEUM = "Fortis Colosseum";
	private static final String SOL_HEREDIT = "Sol Heredit";
	private static final String DOOM_OF_MOKHAIOTL = "Doom of Mokhaiotl";

	// The game's Yama fight duration starts this many ticks before Yama appears (seen in game: appeared on tick
	// 283, died on 610, printed 3:18.00 = 330 ticks; the Timers-CA plugin starts it 3 ticks early too)
	private static final int YAMA_FIGHT_START_BEFORE_SPAWN_TICKS = 3;

	// The fewest tiles the player moves from one tick to the next for it to be a teleport. The teleports to and from
	// the Judge of Yama are 20+ tiles, while walking into the Judge's arena moves the player 3 tiles a tick.
	private static final int MIN_TELEPORT_TILES = 10;

	// A full run, the only kind that gets a duration. Doom can continue past level 8, but only levels 1-8 are timed.
	private static final int COLOSSEUM_FULL_RUN_WAVES = 12;
	private static final int DOOM_FULL_RUN_LEVELS = 8;

	// The duration message arrives on the kill, the game reports the loot around the same time
	private static final int KILL_TIME_MAX_AGE_TICKS = 30;

	// Reward chests are opened some time after the completion message, ~10 minutes
	private static final int CHEST_TIME_MAX_AGE_TICKS = 1000;

	// NPC loot comes on the kill count message's own tick (seen in game), so it only takes a kill count from
	// then, with a tick to spare. Any older one (e.g. an agility lap count) belongs to something else.
	private static final int NPC_KILL_COUNT_MAX_AGE_TICKS = 2;

	// A kill still unclaimed after this had no loot. Above NPC_KILL_COUNT_MAX_AGE_TICKS, and well within
	// KILL_TIME_MAX_AGE_TICKS, so the kill keeps its duration.
	private static final int KILL_WITHOUT_LOOT_TICKS = 10;

	// RuneLite keeps each plugin's on/off state in the "runelite" config group, under the plugin's class name in
	// lower case. No value means the plugin's default, which for the Loot Tracker is on.
	static final String RUNELITE_GROUP = "runelite";
	static final String LOOT_TRACKER_KEY = "loottrackerplugin";

	static final String LOOT_TRACKER_OFF_MESSAGE = "Postie Pete can't send loot while the Loot Tracker plugin is"
		+ " turned off. Turn it on in RuneLite's plugin list.";

	@Inject
	private Client client;

	@Inject
	private PostiePeteConfig config;

	@Inject
	private OkHttpClient okHttpClient;

	@Inject
	private Gson baseGson;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ClientThread clientThread;

	@Inject
	private EventBus eventBus;

	@Inject
	private CollectionLogReader collectionLogReader;

	@Inject
	private CombatAchievementReader combatAchievementReader;

	@Inject
	private PersonalBestReader personalBestReader;

	@Getter
	private final PersonalBestSync personalBestSync = new PersonalBestSync();

	@Inject
	private PersonalBestSyncOverlay personalBestSyncOverlay;

	@Inject
	private CollectionLogSyncOverlay collectionLogSyncOverlay;

	// DEBUG ONLY: one popup overlay per style, so each keeps its own Alt + drag position
	private final Map<PostiePeteConfig.ToastStyle, ToastOverlay> toastOverlays =
		new EnumMap<>(PostiePeteConfig.ToastStyle.class);

	@Inject
	private OverlayManager overlayManager;

	private Gson gson;

	private LootEvent.KillTime lastKillTime;
	private int lastKillTimeTick;
	// The raid chest lastKillTime is kept for when it is a raid's completion time, otherwise null
	private String lastKillTimeRaid;

	private LootEvent.KillTime doomFullRunTime;

	private final WaveRun colosseum = new WaveRun("Wave");
	private final WaveRun doom = new WaveRun("Level");
	private final WaveRun fightCaves = new WaveRun("Wave");
	private final WaveRun inferno = new WaveRun("Wave");

	private final RaidSplits fracturedArchive = new RaidSplits();
	private final TheatreOfBlood theatreOfBlood = new TheatreOfBlood();
	private final ChambersOfXeric chambersOfXeric = new ChambersOfXeric();
	private final CoxRooms coxRooms = new CoxRooms();
	private final TombsOfAmascut tombsOfAmascut = new TombsOfAmascut();
	private final BossPhases yama = BossPhases.yama();
	private final BossPhases phosanisNightmare = BossPhases.phosanisNightmare();
	private final PhosaniNightmare phosaniPhases = new PhosaniNightmare(phosanisNightmare);
	// The bosses whose phases are followed, for their loot
	private final List<BossPhases> bossPhases = List.of(yama, phosanisNightmare);
	// The player's location on the last tick of a Yama fight, to see when they are teleported
	private WorldPoint yamaPlayerLocation;

	private final TripGear tripGear = new TripGear();
	private final FightStarts fightStarts = new FightStarts();
	private final NearbyPlayers nearbyPlayers = new NearbyPlayers();

	// The other players in the scene, from their spawn and despawn events
	private final Set<Player> scenePlayers = new HashSet<>();
	private final RaidTeams raidTeams = new RaidTeams();

	private final KillCounts killCounts = new KillCounts(NPC_KILL_COUNT_MAX_AGE_TICKS, CHEST_TIME_MAX_AGE_TICKS,
		KILL_WITHOUT_LOOT_TICKS);

	// The collection log overview's "most recent item" varp is set to the item ID of each new
	// collection log item. On login the game sends the existing value too, so changes are only
	// treated as new items once the player is fully logged in and a baseline has been taken.
	private boolean collectionLogReady;
	private int lastCollectionLogItemId;

	// Whether the Loot Tracker has been checked since logging in, so the warning shows once per login, not per hop
	private boolean lootTrackerChecked;

	// Endpoint hosts already warned about this plugin being outdated. Added to from OkHttp threads.
	private final Set<String> outdatedHostsWarned = ConcurrentHashMap.newKeySet();

	@Override
	protected void startUp() throws Exception
	{
		// serializeNulls so that optional fields (e.g. a loot event's duration) are always present, as null
		gson = baseGson.newBuilder().serializeNulls().create();
		collectionLogReader.setOnRead(this::onCollectionLogRead);
		eventBus.register(collectionLogReader);
		combatAchievementReader.setOnRead(this::onCombatAchievementsRead);
		eventBus.register(combatAchievementReader);
		personalBestReader.setOnRead(this::onPersonalBestRead);
		personalBestReader.setOnClogEntries(personalBestSync::setClogEntries);
		eventBus.register(personalBestReader);
		overlayManager.add(personalBestSyncOverlay);
		overlayManager.add(collectionLogSyncOverlay);
		clientThread.invokeLater(this::loadPersonalBestSync);
		if (toastOverlays.isEmpty())
		{
			for (PostiePeteConfig.ToastStyle style : PostiePeteConfig.ToastStyle.values())
			{
				toastOverlays.put(style, new ToastOverlay(client, itemManager, style));
			}
		}
		toastOverlays.values().forEach(overlayManager::add);
		clientThread.invokeLater(this::prepareToast);
		// Turned on while already logged in: no login to wait for
		lootTrackerChecked = false;
		clientThread.invokeLater(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				lootTrackerChecked = true;
				warnIfLootTrackerOff();
				// The players already in view, which won't get spawn events
				for (Player player : client.getTopLevelWorldView().players())
				{
					if (player != client.getLocalPlayer())
					{
						scenePlayers.add(player);
					}
				}
			}
		});
		log.debug("Postie Pete started!");
	}

	@Override
	protected void shutDown() throws Exception
	{
		lastKillTime = null;
		lastKillTimeRaid = null;
		doomFullRunTime = null;
		colosseum.reset();
		doom.reset();
		fightCaves.reset();
		inferno.reset();
		fracturedArchive.reset();
		theatreOfBlood.reset();
		chambersOfXeric.reset();
		coxRooms.reset();
		tombsOfAmascut.reset();
		bossPhases.forEach(BossPhases::reset);
		phosaniPhases.reset();
		yamaPlayerLocation = null;
		killCounts.reset();
		tripGear.end();
		fightStarts.reset();
		nearbyPlayers.reset();
		scenePlayers.clear();
		raidTeams.reset();
		collectionLogReady = false;
		lastCollectionLogItemId = 0;
		eventBus.unregister(collectionLogReader);
		collectionLogReader.reset();
		eventBus.unregister(combatAchievementReader);
		combatAchievementReader.reset();
		eventBus.unregister(personalBestReader);
		personalBestReader.reset();
		personalBestSync.reset();
		overlayManager.remove(personalBestSyncOverlay);
		overlayManager.remove(collectionLogSyncOverlay);
		for (ToastOverlay overlay : toastOverlays.values())
		{
			overlayManager.remove(overlay);
			overlay.hide();
		}
		outdatedHostsWarned.clear();
		log.debug("Postie Pete stopped!");
	}

	/**
	 * Fired by the Loot Tracker plugin, for NPC kills and for non-NPC sources (reward chests,
	 * clue caskets etc.). Both are sent as the same loot event, so the API can treat them the same way. The
	 * source is named by the kill count message that came with the loot, or else by the Loot Tracker.
	 *
	 * NPC loot is the list the game itself reports for the kill, wherever the items end up. RuneLite's
	 * NpcLootReceived only sees items that land under the dead NPC, so it misses bosses like the Mad Angel.
	 * Pickpocket and player kill loot have their own types and are not sent.
	 */
	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null)
		{
			return;
		}

		if (event.getType() == LootRecordType.NPC)
		{
			onNpcLoot(localPlayer, event);
			return;
		}

		if (event.getType() != LootRecordType.EVENT)
		{
			return;
		}

		int tick = client.getTickCount();
		LootEvent.KillTime completionTime = consumeKillTime(event.getName(), chestKillTimeMaxAge(event.getName()));
		Integer fightTimeStart = fightStartTick(completionTime);
		LootEvent.Kill kill = killCounts.claimForChest(event.getName(), tick);
		Integer firstHit = kill != null ? fightStarts.take(kill.getName(), tick) : null;
		Integer wave = null;
		List<LootEvent.Split> splits = null;
		LootEvent.Points points = null;
		Integer invocation = null;
		WaveRun.Run run = null;
		// Chests with a kill count message are boss kills, and so are these activities' chests without one
		boolean bossKill = kill != null;

		// Loot can be claimed after any wave / delve level. Send how far the run got, and a duration
		// only for a full run. A full Colosseum run's time comes from the game's "Colosseum duration:" message
		// (seen in game), or else the run time the game keeps.
		// A full Doom run's comes from its "Delve level 1 - 8 duration:" message.
		if (COLOSSEUM.equals(event.getName()))
		{
			wave = colosseum.lastWave();
			run = colosseum.consume();
			// A full run's kill count message is Sol Heredit's. The loot keeps the Colosseum's name, so full and
			// partial runs stay one source.
			LootEvent.Kill solHeredit = killCounts.claimForChest(SOL_HEREDIT, tick);
			if (solHeredit != null)
			{
				kill = new LootEvent.Kill(COLOSSEUM, solHeredit.getCount());
			}
			if (wave == null || wave < COLOSSEUM_FULL_RUN_WAVES)
			{
				completionTime = null;
			}
			else if (completionTime == null)
			{
				completionTime = notNewPersonalBest(ticksToSeconds(client.getVarpValue(VarPlayerID.COLOSSEUM_TOTAL_DURATION)));
			}
			bossKill = true;
		}
		else if (DOOM_OF_MOKHAIOTL.equals(event.getName()))
		{
			// The Loot Tracker passes the delve level as metadata
			wave = event.getMetadata() instanceof Integer ? (Integer) event.getMetadata() : null;
			run = doom.consume();
			completionTime = wave != null && wave >= DOOM_FULL_RUN_LEVELS ? doomFullRunTime : null;
			bossKill = true;
		}
		else if (FracturedArchive.LOOT_SOURCE.equals(event.getName()))
		{
			splits = fracturedArchive.consumeSplits();
			bossKill = true;
		}
		else if (RaidTeams.THEATRE_OF_BLOOD.equals(event.getName()))
		{
			splits = theatreOfBlood.consumeSplits();
		}
		else if (RaidTeams.CHAMBERS_OF_XERIC.equals(event.getName()))
		{
			splits = chambersOfXeric.consumeSplits();
			points = chambersOfXeric.consumePoints();
		}
		else if (RaidTeams.TOMBS_OF_AMASCUT.equals(event.getName()))
		{
			splits = tombsOfAmascut.consumeSplits();
			invocation = tombsOfAmascut.consumeInvocation();
			points = tombsOfAmascut.consumePoints();
		}
		Integer runStart = run != null ? run.getStartTick() : null;
		if (run != null)
		{
			splits = run.getSplits();
		}
		doomFullRunTime = null;

		// Raids have the game's party size, read when the raid was completed
		boolean raidChest = event.getName() != null && event.getName().equals(RaidTeams.chestName(event.getName()));
		LootEvent.Team raidTeam = raidChest ? raidTeams.takeTeam(event.getName()) : null;
		bossKill |= raidChest;

		// A chest with no time from the game (e.g. Barrows) is timed from the first hit. Runs and raids keep
		// their own rules above.
		if (completionTime == null && run == null && !raidChest)
		{
			completionTime = timeFromFirstHit(firstHit, tick);
		}

		if (!config.sendLoot())
		{
			return;
		}

		PlayerItems gear = bossKill ? tripGear() : null;
		LootEvent.Team team;
		if (raidChest)
		{
			team = raidTeam;
		}
		else
		{
			team = bossKill ? teamFor(kill != null ? kill.getName() : null, firstKnown(runStart, fightTimeStart, firstHit), tick) : null;
		}
		postEvent(new LootEvent(common(localPlayer),
			LootEvent.Source.of(event.getName(), kill, null, completionTime, wave, splits).withPoints(points)
				.withInvocation(invocation),
			toDrops(event.getItems()), gear, team));
	}

	private void onNpcLoot(Player localPlayer, LootReceived event)
	{
		// Consumed even when loot isn't sent, so it can't be attached to a later kill
		int tick = client.getTickCount();
		// Loot that comes some time after its kill only takes a kill count that names it, like a chest's
		boolean lateLoot = LATE_NPC_LOOT.contains(event.getName());
		LootEvent.KillTime killTime = consumeKillTime(null, lateLoot ? CHEST_TIME_MAX_AGE_TICKS : KILL_TIME_MAX_AGE_TICKS);
		Integer fightTimeStart = fightStartTick(killTime);
		LootEvent.Kill kill = lateLoot ? killCounts.claimForChest(event.getName(), tick) : killCounts.claimForNpcLoot(tick);
		Integer firstHit = kill != null ? fightStarts.take(kill.getName(), tick) : null;
		// Bosses the game prints no time for (e.g. Corp) are timed from the first hit
		if (killTime == null)
		{
			killTime = timeFromFirstHit(firstHit, tick);
		}
		List<LootEvent.Split> splits = null;
		for (BossPhases fight : bossPhases)
		{
			if (fight.isBoss(event.getName()) || kill != null && fight.isBoss(kill.getName()))
			{
				splits = fight.consumeSplits(tick);
			}
		}
		log.debug("NPC loot: {} (tick {}), kill count {}", event.getName(), tick, kill);
		if (!config.sendLoot())
		{
			return;
		}

		// Only kills with a kill count message are boss kills
		PlayerItems gear = kill != null ? tripGear() : null;
		LootEvent.Team team = kill != null ? teamFor(kill.getName(), firstKnown(fightTimeStart, firstHit), tick) : null;
		postEvent(new LootEvent(common(localPlayer),
			LootEvent.Source.of(event.getName(), kill, npcId(event.getMetadata()), killTime, null, splits),
			toDrops(event.getItems()), gear, team));
	}

	/**
	 * How old a kill time can be and still belong to this event loot. Raid chests and the Colosseum and Doom
	 * chests are opened long after their completion time is printed. Other loot only takes a time printed with it,
	 * so a leftover time (e.g. an agility lap's) can't end up on a clue casket or a Barrows chest.
	 */
	static int chestKillTimeMaxAge(String lootName)
	{
		boolean raidChest = lootName != null && lootName.equals(RaidTeams.chestName(lootName));
		return raidChest || COLOSSEUM.equals(lootName) || DOOM_OF_MOKHAIOTL.equals(lootName)
			? CHEST_TIME_MAX_AGE_TICKS
			: KILL_TIME_MAX_AGE_TICKS;
	}

	/**
	 * The Loot Tracker passes the NPC id as the metadata of NPC loot, except for a few NPCs where it
	 * passes a map instead (Cave horror has the id under "id"). Anything else has no id.
	 */
	static Integer npcId(Object metadata)
	{
		if (metadata instanceof Integer)
		{
			return (Integer) metadata;
		}
		if (metadata instanceof Map && ((Map<?, ?>) metadata).get("id") instanceof Integer)
		{
			return (Integer) ((Map<?, ?>) metadata).get("id");
		}
		return null;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		// LOGGED_IN also follows every loading screen, so only a real logout or hop resets this
		GameState state = event.getGameState();
		if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING || state == GameState.CONNECTION_LOST)
		{
			collectionLogReady = false;
			// Game ticks before and after aren't comparable, and the account can change
			tripGear.end();
			fightStarts.reset();
			nearbyPlayers.reset();
			scenePlayers.clear();
			colosseum.onLogout();
			doom.onLogout();
			fightCaves.onLogout();
			inferno.onLogout();
			bossPhases.forEach(BossPhases::reset);
			phosaniPhases.reset();
			yamaPlayerLocation = null;
		}

		// The Loot Tracker warning shows once per login, so a hop doesn't repeat it
		if (state == GameState.LOGIN_SCREEN)
		{
			lootTrackerChecked = false;
		}
		else if (state == GameState.LOGGED_IN && !lootTrackerChecked)
		{
			lootTrackerChecked = true;
			// Once the login's game state change has been handled, so the chatbox is ready
			clientThread.invokeLater(this::warnIfLootTrackerOff);
		}
	}

	/**
	 * Takes the collection log baseline on the first tick after logging in (or after the plugin is
	 * enabled mid-session), by which point the game has sent the existing value.
	 */
	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (!collectionLogReady && client.getGameState() == GameState.LOGGED_IN)
		{
			lastCollectionLogItemId = client.getVarpValue(VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM0);
			collectionLogReady = true;
			log.debug("Collection log baseline: {}", lastCollectionLogItemId);
		}

		int tick = client.getTickCount();
		recordNearbyPlayers(tick);
		if (tick % PRUNE_INTERVAL_TICKS == 0)
		{
			fightStarts.prune(tick);
			nearbyPlayers.prune(tick);
		}

		LootEvent.Kill killWithoutLoot = killCounts.takeKillWithoutLoot(client.getTickCount());
		if (killWithoutLoot != null)
		{
			onKillWithoutLoot(killWithoutLoot);
		}

		checkCoxRooms();
		checkBossPhasesLeft(tick);
		checkYamaTeleport(tick);
	}

	/**
	 * Forgets the boss fights the player has left (e.g. died or teleported out): they are all fought in an
	 * instance.
	 */
	private void checkBossPhasesLeft(int tick)
	{
		if (client.getTopLevelWorldView().isInstance())
		{
			return;
		}
		for (BossPhases fight : bossPhases)
		{
			if (fight.isActive())
			{
				log.debug("Left the {} fight (tick {})", fight.boss(), tick);
				fight.reset();
			}
		}
	}

	/**
	 * Moves the Yama fight on to its next part when the player has been teleported: to the Judge of Yama, or back
	 * to Yama.
	 */
	private void checkYamaTeleport(int tick)
	{
		Player localPlayer = client.getLocalPlayer();
		if (!yama.isActive() || localPlayer == null)
		{
			yamaPlayerLocation = null;
			return;
		}

		WorldPoint location = localPlayer.getWorldLocation();
		WorldPoint previous = yamaPlayerLocation;
		yamaPlayerLocation = location;
		if (previous != null && previous.distanceTo(location) >= MIN_TELEPORT_TILES)
		{
			log.debug("Teleported in the Yama fight from {} to {} (tick {})", previous, location, tick);
			yama.next(tick);
		}
	}

	/**
	 * Yama appearing starts his fight. Not when he comes back into view during a fight.
	 */
	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		if (event.getNpc().getId() == NpcID.YAMA && !yama.isActive())
		{
			int tick = client.getTickCount();
			log.debug("Yama appeared (tick {})", tick);
			yama.start(tick - YAMA_FIGHT_START_BEFORE_SPAWN_TICKS);
		}
	}

	/**
	 * Yama's health reaching 0 ends his fight, where the game's fight duration ends, some ticks before the kill
	 * count message.
	 */
	@Subscribe
	public void onActorDeath(ActorDeath event)
	{
		if (event.getActor() instanceof NPC && ((NPC) event.getActor()).getId() == NpcID.YAMA)
		{
			int tick = client.getTickCount();
			log.debug("Yama died (tick {})", tick);
			yama.finish(tick);
		}
	}

	/**
	 * Phosani's Nightmare's and her pillars' form changes mark her phases.
	 */
	@Subscribe
	public void onNpcChanged(NpcChanged event)
	{
		int oldId = event.getOld().getId();
		int newId = event.getNpc().getId();
		if (oldId == NpcID.NIGHTMARE_CHALLENGE_INITIAL || PhosaniNightmare.isFightForm(oldId))
		{
			int tick = client.getTickCount();
			log.debug("Phosani's Nightmare changed from {} to {} (tick {})", oldId, newId, tick);
			phosaniPhases.onFormChanged(oldId, newId, tick);
		}
		else if (PhosaniNightmare.isPillar(oldId) || PhosaniNightmare.isPillar(newId))
		{
			int tick = client.getTickCount();
			log.debug("Phosani's Nightmare pillar changed from {} to {} (tick {})", oldId, newId, tick);
			phosaniPhases.onPillarChanged(oldId, newId, tick);
		}
	}

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned event)
	{
		GameObject object = event.getGameObject();
		if (!CoxRooms.isObstacle(object.getId()))
		{
			return;
		}
		WorldView worldView = client.getTopLevelWorldView();
		if (!worldView.isInstance())
		{
			return;
		}
		Point scene = object.getSceneMinLocation();
		int plane = object.getPlane();
		String room = CoxRooms.roomName(
			worldView.getInstanceTemplateChunks()[plane][scene.getX() / Constants.CHUNK_SIZE][scene.getY() / Constants.CHUNK_SIZE]);
		if (room != null)
		{
			coxRooms.onObstacleSpawned(room,
				new WorldPoint(worldView.getBaseX() + scene.getX(), worldView.getBaseY() + scene.getY(), plane));
		}
	}

	/**
	 * Completes each Chambers of Xeric room whose obstacle has stopped blocking its tile. A room whose obstacle is
	 * out of view isn't followed any further, so its time goes to the next room's.
	 */
	private void checkCoxRooms()
	{
		if (coxRooms.obstacles().isEmpty())
		{
			return;
		}
		WorldView worldView = client.getTopLevelWorldView();
		CollisionData[] collisionMaps = worldView.getCollisionMaps();
		Iterator<Map.Entry<String, WorldPoint>> obstacles = coxRooms.obstacles().entrySet().iterator();
		while (obstacles.hasNext())
		{
			Map.Entry<String, WorldPoint> obstacle = obstacles.next();
			WorldPoint location = obstacle.getValue();
			int x = location.getX() - worldView.getBaseX();
			int y = location.getY() - worldView.getBaseY();
			if (collisionMaps == null || location.getPlane() != worldView.getPlane())
			{
				obstacles.remove();
				continue;
			}
			int[][] flags = collisionMaps[location.getPlane()].getFlags();
			if (x < 0 || x >= flags.length || y < 0 || y >= flags[x].length)
			{
				obstacles.remove();
			}
			else if ((flags[x][y] & CollisionDataFlag.BLOCK_MOVEMENT_OBJECT) == 0)
			{
				int raidTicks = client.getVarbitValue(VarbitID.RAIDS_TIMER);
				log.debug("Chambers of Xeric room {} completed at {} ticks", obstacle.getKey(), raidTicks);
				chambersOfXeric.onRoomCompleted(obstacle.getKey(), raidTicks);
				obstacles.remove();
			}
		}
	}

	/**
	 * A kill the game reported no loot for (e.g. the Inferno), sent as loot with no drops so it still counts as a
	 * kill with its duration. The source is the kill count message's name, with no Loot Tracker name.
	 */
	private void onKillWithoutLoot(LootEvent.Kill kill)
	{
		// Consumed even when loot isn't sent, so they can't be attached to a later kill
		LootEvent.KillTime killTime = consumeKillTime(null, KILL_TIME_MAX_AGE_TICKS);
		Integer fightTimeStart = fightStartTick(killTime);
		Integer firstHit = fightStarts.take(kill.getName(), client.getTickCount());
		WaveRun.Run run = null;
		Integer wave = null;
		WaveRun waveRun = FIGHT_CAVES_KILL.equals(kill.getName()) ? fightCaves
			: INFERNO_KILL.equals(kill.getName()) ? inferno
			: null;
		if (waveRun != null)
		{
			// How far the run got, like the Colosseum's and Doom's: the last wave, 63 / 69 for a full run
			wave = waveRun.lastWave();
			run = waveRun.consume();
		}
		if (killTime == null && run == null)
		{
			killTime = timeFromFirstHit(firstHit, client.getTickCount());
		}

		Player localPlayer = client.getLocalPlayer();
		log.debug("Kill without loot: {} {}, duration {}", kill.getName(), kill.getCount(), killTime);
		if (localPlayer == null || !config.sendLoot())
		{
			return;
		}

		Integer runStart = run != null ? run.getStartTick() : null;
		PlayerItems gear = tripGear();
		LootEvent.Team team = teamFor(kill.getName(), firstKnown(runStart, fightTimeStart, firstHit), client.getTickCount());
		postEvent(new LootEvent(common(localPlayer),
			LootEvent.Source.of(null, kill, null, killTime, wave, run != null ? run.getSplits() : null),
			Collections.emptyList(), gear, team));
	}

	/**
	 * Whether the kill count name is a skilling boss's, whose crowd isn't a team.
	 */
	private static boolean isSkillingBoss(String killName)
	{
		return NO_TEAM.stream().anyMatch(name -> name.equalsIgnoreCase(killName));
	}

	/**
	 * The team for a boss kill other than a raid: the player plus every other player who was near them at some
	 * point between the fight's start and the kill, or in the last {@link FightStarts#STALE_TICKS} if the start
	 * isn't known. Null for skilling bosses, whose crowd isn't a team.
	 */
	private LootEvent.Team teamFor(String killName, Integer fightStartTick, int tick)
	{
		if (killName != null && isSkillingBoss(killName))
		{
			return null;
		}
		int from = fightStartTick != null ? fightStartTick : tick - FightStarts.STALE_TICKS;
		return new LootEvent.Team(1 + nearbyPlayers.count(from, tick));
	}

	/**
	 * The first tick that is known, or null.
	 */
	private static Integer firstKnown(Integer... ticks)
	{
		for (Integer tick : ticks)
		{
			if (tick != null)
			{
				return tick;
			}
		}
		return null;
	}

	/**
	 * The game's party size for a raid right now, from its party slots, or null if it has none or none are in use.
	 * A kill that isn't a raid has no chest name, which the map can't look up.
	 */
	private Integer raidPartySize(String chestName)
	{
		int[] slots = chestName != null ? RAID_PARTY_SLOTS.get(chestName) : null;
		if (slots == null)
		{
			return null;
		}
		int[] values = new int[slots.length];
		for (int i = 0; i < slots.length; i++)
		{
			values[i] = client.getVarbitValue(slots[i]);
		}
		int size = RaidTeams.occupiedSlots(values);
		return size > 0 ? size : null;
	}

	/**
	 * Keeps the other players in the scene, so the ones near the player can be found without scanning the scene.
	 */
	@Subscribe
	public void onPlayerSpawned(PlayerSpawned event)
	{
		if (event.getPlayer() != client.getLocalPlayer())
		{
			scenePlayers.add(event.getPlayer());
		}
	}

	@Subscribe
	public void onPlayerDespawned(PlayerDespawned event)
	{
		scenePlayers.remove(event.getPlayer());
	}

	/**
	 * Records the other players within {@link NearbyPlayers#RADIUS_TILES} of the player, while a fight is going on
	 * (a hit in the last {@link FightStarts#STALE_TICKS}), to count the team of a kill.
	 */
	private void recordNearbyPlayers(int tick)
	{
		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null || scenePlayers.isEmpty() || fightStarts.current(tick) == null)
		{
			return;
		}

		WorldPoint here = localPlayer.getWorldLocation();
		for (Player player : scenePlayers)
		{
			if (player.getWorldLocation().distanceTo(here) <= NearbyPlayers.RADIUS_TILES)
			{
				nearbyPlayers.onNear(player.getName(), tick);
			}
		}
	}

	/**
	 * The player's items at the start of the current trip, or null if there is none (e.g. the player didn't land
	 * a hit) or sending gear is turned off.
	 */
	private PlayerItems tripGear()
	{
		return config.sendGear() ? tripGear.get(client.getTickCount()) : null;
	}

	/**
	 * The tick the fight started, from a kill time just returned by {@link #consumeKillTime}: the tick its
	 * message came on, less the time. Null if there is no kill time.
	 */
	private Integer fightStartTick(LootEvent.KillTime killTime)
	{
		// lastKillTimeTick is left as it was when the kill time was consumed
		return killTime != null ? lastKillTimeTick - WaveRun.secondsToTicks(killTime.getDuration()) : null;
	}

	/**
	 * The plugin's own kill time, for a kill the game printed no time for: game ticks from the first hit until
	 * now, never a new personal best. Null if the first hit isn't known.
	 */
	private static LootEvent.KillTime timeFromFirstHit(Integer firstHitTick, int tick)
	{
		return firstHitTick != null ? new LootEvent.KillTime(WaveRun.ticksToSeconds(tick - firstHitTick), false) : null;
	}

	/**
	 * Counts the player's own hits on NPCs, so kills the game prints no time for know when their fight started,
	 * and the first hit of a trip takes the gear snapshot.
	 */
	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		// Yama's and Phosani's Nightmare's fights start when they appear and wake up. Anyone's first hit is only a
		// fallback (e.g. the plugin was turned on mid-fight). Not a hit on a dead Yama, which would start a new
		// fight before the loot took the last one's splits.
		if (event.getActor() instanceof NPC)
		{
			int npcId = ((NPC) event.getActor()).getId();
			if (npcId == NpcID.YAMA && !event.getActor().isDead())
			{
				yama.onHit(client.getTickCount());
			}
			else if (PhosaniNightmare.isFightForm(npcId))
			{
				phosanisNightmare.onHit(client.getTickCount());
			}
		}

		if (!event.getHitsplat().isMine() || !(event.getActor() instanceof NPC))
		{
			return;
		}

		NPC npc = (NPC) event.getActor();
		int tick = client.getTickCount();
		fightStarts.onHit(FightStarts.key(npc.getId(), npc.getName()), tick);
		tripGear.onHit(tick, this::capturePlayerItems);
	}

	/**
	 * Opening the bank ends the trip: the next hit is the start of a new one, with a new gear setup.
	 */
	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() == InventoryID.BANK)
		{
			tripGear.end();
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		// The game sends the Tombs of Amascut personal points at the end of the raid only
		if (event.getVarpId() == VarPlayerID.TOA_PERSONAL_CONTRIBUTION && event.getVarbitId() == -1)
		{
			if (event.getValue() > 0)
			{
				log.debug("Tombs of Amascut personal points: {}", event.getValue());
				tombsOfAmascut.onPersonalPoints(event.getValue());
			}
			return;
		}

		if (event.getVarpId() != VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM0 || event.getVarbitId() != -1)
		{
			return;
		}

		int itemId = event.getValue();
		if (!collectionLogReady)
		{
			log.debug("Ignoring collection log varp change to {} during login", itemId);
			return;
		}
		if (itemId <= 0 || itemId == lastCollectionLogItemId)
		{
			return;
		}
		lastCollectionLogItemId = itemId;

		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null || !config.sendCollectionLog())
		{
			return;
		}

		String itemName = itemManager.getItemComposition(itemId).getName();
		postEvent(new CollectionLogEvent(common(localPlayer), itemName, itemId));
	}

	/**
	 * Warns straight away when the Loot Tracker is turned off, or loot sending is turned on while it is off.
	 */
	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		boolean lootTrackerChanged = RUNELITE_GROUP.equals(event.getGroup()) && LOOT_TRACKER_KEY.equals(event.getKey());
		boolean sendLootChanged = PostiePeteConfig.GROUP.equals(event.getGroup())
			&& PostiePeteConfig.SEND_LOOT_KEY.equals(event.getKey());
		if (lootTrackerChanged || sendLootChanged)
		{
			clientThread.invokeLater(this::warnIfLootTrackerOff);
		}

		if (!PostiePeteConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}
		// DEBUG ONLY: the Send popup "button" fires on every tick or untick
		if (PostiePeteConfig.TEST_TOAST_KEY.equals(event.getKey()))
		{
			EventPopup.Parsed parsed = EventPopup.fromPaste(gson, config.testPayload());
			deliverPopups(parsed.popups, parsed.warnings, Delivery.TEST);
		}
		else if (PostiePeteConfig.SYNC_PERSONAL_BESTS_KEY.equals(event.getKey()))
		{
			// Turning it on starts over
			if (Boolean.parseBoolean(event.getNewValue()))
			{
				clientThread.invokeLater(() ->
				{
					personalBestSync.reset();
					savePersonalBestSync();
				});
			}
		}
		else
		{
			clientThread.invokeLater(this::prepareToast);
		}
	}

	private enum Delivery
	{
		// From an endpoint's response: queued behind any popups that are up
		ENDPOINT,
		// DEBUG ONLY: Send popup, replacing whatever is up
		TEST
	}

	/**
	 * Shows popups in the style the player picked. Test popups' warnings go to the chat box. Item IDs the game doesn't
	 * have are left out here, on the client thread, since the item manager would otherwise keep trying to draw them.
	 */
	private void deliverPopups(List<EventPopup> popups, List<String> warnings, Delivery delivery)
	{
		clientThread.invokeLater(() ->
		{
			List<String> notes = new ArrayList<>(warnings);
			dropUnknownItems(popups, notes);
			for (String note : notes)
			{
				if (delivery == Delivery.ENDPOINT)
				{
					log.debug("Popup from endpoint: {}", note);
				}
				else
				{
					client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Popup payload: " + note, null);
				}
			}
			ToastOverlay overlay = prepareToast();
			if (delivery == Delivery.ENDPOINT)
			{
				overlay.enqueue(popups);
			}
			else
			{
				overlay.show(popups);
			}
		});
	}

	private void dropUnknownItems(List<EventPopup> popups, List<String> warnings)
	{
		int itemCount = client.getItemCount();
		for (EventPopup popup : popups)
		{
			popup.dropUnknownItems(id -> id < itemCount, warnings);
		}
	}

	/**
	 * Hides every popup style except the chosen one and gives it the current frame and celebration settings, so only
	 * one popup is ever on screen. Returns the chosen style's overlay. Client thread only.
	 */
	private ToastOverlay prepareToast()
	{
		ToastOverlay active = toastOverlays.get(config.popupStyle());
		boolean plain = config.popupFrame() == PostiePeteConfig.ToastFrame.PLAIN;
		for (ToastOverlay overlay : toastOverlays.values())
		{
			overlay.plainFrame = plain;
			overlay.celebration = config.popupCelebration();
			if (overlay != active)
			{
				overlay.hide();
			}
		}
		return active;
	}

	/**
	 * Loot only reaches this plugin through the Loot Tracker's LootReceived event, so with the Loot Tracker
	 * turned off nothing is sent. Tells the player in chat, if they are logged in and want loot sent.
	 */
	private void warnIfLootTrackerOff()
	{
		if (client.getGameState() != GameState.LOGGED_IN || !config.sendLoot()
			|| isPluginOn(configManager.getConfiguration(RUNELITE_GROUP, LOOT_TRACKER_KEY)))
		{
			return;
		}
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", LOOT_TRACKER_OFF_MESSAGE, null);
	}

	/**
	 * Reads a plugin's on/off config value: on unless it says "false". No value means on, the Loot Tracker's default.
	 */
	static boolean isPluginOn(String value)
	{
		return value == null || Boolean.parseBoolean(value);
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		int tick = client.getTickCount();

		// The Chambers of Xeric tells its party when the raid starts, when each level is completed, and when the
		// raid is completed
		if (event.getType() == ChatMessageType.FRIENDSCHATNOTIFICATION)
		{
			onRaidPartyMessage(Text.removeTags(event.getMessage()), tick);
			return;
		}

		if (event.getType() != ChatMessageType.GAMEMESSAGE && event.getType() != ChatMessageType.SPAM)
		{
			return;
		}

		Matcher matcher = COLOSSEUM_WAVE_PATTERN.matcher(event.getMessage());
		if (matcher.lookingAt())
		{
			int wave = Integer.parseInt(matcher.group("wave"));
			Double duration = optionalDuration(matcher);
			// Waves 1-11 show their own time, but wave 12 shows the whole run's (seen in game)
			if (wave == COLOSSEUM_FULL_RUN_WAVES && duration != null)
			{
				duration = colosseum.ownTime(wave, duration);
			}
			colosseum.onWaveCompleted(wave, duration, tick);
			return;
		}

		matcher = DOOM_LEVEL_PATTERN.matcher(event.getMessage());
		if (matcher.lookingAt())
		{
			String deep = matcher.group("deep");
			int level = Integer.parseInt(deep != null ? deep : matcher.group("level"));
			if (level == 1)
			{
				doomFullRunTime = null;
			}
			doom.onWaveCompleted(level, optionalDuration(matcher), tick);
			return;
		}

		// Checked before KILL_DURATION_PATTERN, which would also match it
		matcher = DOOM_FULL_RUN_PATTERN.matcher(event.getMessage());
		if (matcher.find())
		{
			doomFullRunTime = parseKillTime(matcher);
			return;
		}

		matcher = DOOM_TOTAL_DURATION_PATTERN.matcher(event.getMessage());
		if (matcher.lookingAt())
		{
			return;
		}

		String message = Text.removeTags(event.getMessage());

		if (message.equals(FracturedArchive.RUN_START_MESSAGE))
		{
			fracturedArchive.onRunStarted();
			return;
		}

		matcher = TZHAAR_WAVE_PATTERN.matcher(message);
		if (matcher.matches())
		{
			WaveRun tzhaarRun = tzhaarRun();
			if (tzhaarRun != null)
			{
				tzhaarRun.onWaveStarted(Integer.parseInt(matcher.group("wave")), tick);
			}
			return;
		}

		// Checked before the Fractured Archive's, which has the same message, and KILL_DURATION_PATTERN: a
		// challenge's duration isn't the raid's time
		if (tombsOfAmascut.onChallengeMessage(message, client.getVarbitValue(VarbitID.TOA_CLIENT_RAID_LEVEL)))
		{
			LootEvent.KillTime completionTime = TombsOfAmascut.completionTime(event.getMessage());
			if (completionTime != null)
			{
				setKillTime(completionTime, tick, RaidTeams.TOMBS_OF_AMASCUT);
			}
			return;
		}

		// Checked before KILL_DURATION_PATTERN, which also matches these. A boss's duration
		// isn't a kill time: the raid's loot gets the total completion time.
		matcher = TFA_BOSS_COMPLETE_PATTERN.matcher(message);
		if (matcher.lookingAt())
		{
			fracturedArchive.onBossCompleted(matcher.group("boss"), parseDuration(matcher.group("time")));
			return;
		}

		// Also checked before KILL_DURATION_PATTERN: a room's duration isn't the raid's time
		if (theatreOfBlood.onRoomMessage(message))
		{
			LootEvent.KillTime completionTime = TheatreOfBlood.completionTime(event.getMessage());
			if (completionTime != null)
			{
				setKillTime(completionTime, tick, RaidTeams.THEATRE_OF_BLOOD);
			}
			return;
		}

		matcher = KILL_DURATION_PATTERN.matcher(event.getMessage());
		if (matcher.find())
		{
			setKillTime(parseKillTime(matcher), tick, killTimeRaid(message));
			return;
		}

		// Not returned: the Fractured Archive's completion message below is also a kill count message
		LootEvent.Kill killCount = killCounts.onMessage(event.getMessage(), tick);
		if (killCount != null)
		{
			log.debug("Kill count: {} {} (tick {})", killCount.getName(), killCount.getCount(), tick);
			// The last Fight Caves / Inferno wave ends with the kill
			if (FIGHT_CAVES_KILL.equals(killCount.getName()))
			{
				fightCaves.finish(tick);
			}
			else if (INFERNO_KILL.equals(killCount.getName()))
			{
				inferno.finish(tick);
			}
			for (BossPhases fight : bossPhases)
			{
				if (fight.isBoss(killCount.getName()))
				{
					fight.finish(tick);
				}
			}

			// A raid's completion: its party is still in the slots, the chest is opened later
			String raidChest = RaidTeams.chestName(killCount.getName());
			raidTeams.onCompleted(raidChest, raidPartySize(raidChest));
		}

		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null)
		{
			return;
		}

		// Keep the run's splits for the chest, which is opened later
		if (message.startsWith(FracturedArchive.COMPLETION_MESSAGE))
		{
			fracturedArchive.onRaidCompleted();
			return;
		}

		matcher = COMBAT_ACHIEVEMENT_PATTERN.matcher(message);
		if (matcher.matches() && config.sendCombatAchievement())
		{
			String id = matcher.group("id");
			postEvent(new CombatAchievementEvent(common(localPlayer),
				matcher.group("tier").toLowerCase(), matcher.group("task"), id == null ? null : Integer.valueOf(id)));
		}
	}

	/**
	 * A message to the raid's party, tags removed: the Chambers of Xeric's start, a level's completion, or the
	 * raid's completion with its time, party size and scaling setting.
	 */
	private void onRaidPartyMessage(String message, int tick)
	{
		if (message.startsWith(ChambersOfXeric.RAID_START_MESSAGE))
		{
			chambersOfXeric.onRaidStarted();
			return;
		}

		Matcher matcher = ChambersOfXeric.LEVEL_COMPLETE_PATTERN.matcher(message);
		if (matcher.find())
		{
			chambersOfXeric.onLevelCompleted(matcher.group("level"), parseDuration(matcher.group("time")),
				client.getVarbitValue(VarbitID.RAIDS_TIMER));
			return;
		}

		if (message.startsWith(ChambersOfXeric.RAID_COMPLETE_MESSAGE))
		{
			// The players in the party, and the scaling setting the party can raise the raid's scale with
			int size = client.getVarbitValue(VarbitID.RAIDS_CLIENT_PARTYSIZE);
			int scaling = client.getVarbitValue(VarbitID.RAIDS_SCALING);
			log.debug("Chambers of Xeric completed, party size {}, scaling {}", size, scaling);
			raidTeams.onCompleted(RaidTeams.CHAMBERS_OF_XERIC, size, scaling);

			// The raid's time is the chest's, and ends the Great Olm's split
			LootEvent.KillTime raidTime = ChambersOfXeric.completionTime(message);
			if (raidTime != null)
			{
				setKillTime(raidTime, tick, RaidTeams.CHAMBERS_OF_XERIC);
			}
			// Read when the raid is completed, like RuneLite's raids plugin does
			chambersOfXeric.onRaidCompleted(raidTime != null ? raidTime.getDuration() : null,
				client.getVarbitValue(VarbitID.RAIDS_CLIENT_PARTYSCORE), client.getVarpValue(VarPlayerID.RAIDS_PLAYERSCORE));
		}
	}

	/**
	 * The time group of a wave or delve level message in seconds, or null if the message had none.
	 */
	private static Double optionalDuration(Matcher matcher)
	{
		String time = matcher.group("time");
		return time != null ? parseDuration(time) : null;
	}

	/**
	 * The Fight Caves or Inferno run the player is in, by map region, or null if in neither.
	 */
	private WaveRun tzhaarRun()
	{
		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null)
		{
			return null;
		}

		int region = WorldPoint.fromLocalInstance(client, localPlayer.getLocalLocation()).getRegionID();
		if (region == FIGHT_CAVES_REGION)
		{
			return fightCaves;
		}
		if (region == INFERNO_REGION)
		{
			return inferno;
		}
		return null;
	}

	/**
	 * The player's equipment, inventory, rune pouch and quiver right now.
	 */
	private PlayerItems capturePlayerItems()
	{
		Map<String, PlayerItems.SlotItem> equipment = new LinkedHashMap<>();
		ItemContainer worn = client.getItemContainer(InventoryID.WORN);
		if (worn != null)
		{
			for (EquipmentInventorySlot slot : EquipmentInventorySlot.values())
			{
				Item item = worn.getItem(slot.getSlotIdx());
				if (item != null && item.getId() > 0)
				{
					equipment.put(slot.name(), new PlayerItems.SlotItem(item.getId(), item.getQuantity()));
				}
			}
		}

		Map<String, PlayerItems.SlotItem> inventory = new LinkedHashMap<>();
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		if (inv != null)
		{
			Item[] items = inv.getItems();
			for (int slot = 0; slot < items.length; slot++)
			{
				if (items[slot].getId() > 0)
				{
					inventory.put(String.valueOf(slot), new PlayerItems.SlotItem(items[slot].getId(), items[slot].getQuantity()));
				}
			}
		}

		return new PlayerItems(equipment, inventory, captureRunePouch(), captureQuiver());
	}

	/**
	 * Raw contents of the extra ammo slot (Dizana's quiver / bolt pouch). The game retains this
	 * even when no quiver is worn, so the API decides whether it applies based on the equipment.
	 */
	private PlayerItems.SlotItem captureQuiver()
	{
		int ammoId = client.getVarpValue(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO);
		int ammoQuantity = client.getVarpValue(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT);
		if (ammoId <= 0 || ammoQuantity <= 0)
		{
			return null;
		}
		return new PlayerItems.SlotItem(ammoId, ammoQuantity);
	}

	/**
	 * Raw contents of the rune pouch. The game retains this even when no pouch is carried,
	 * so the API decides whether it applies based on the inventory. Null if the pouch is empty.
	 */
	private List<PlayerItems.SlotItem> captureRunePouch()
	{
		EnumComposition runeEnum = client.getEnum(EnumID.RUNEPOUCH_RUNE);
		List<PlayerItems.SlotItem> runes = new ArrayList<>();
		for (int i = 0; i < RUNE_POUCH_TYPE_VARBITS.length; i++)
		{
			int type = client.getVarbitValue(RUNE_POUCH_TYPE_VARBITS[i]);
			int quantity = client.getVarbitValue(RUNE_POUCH_QUANTITY_VARBITS[i]);
			if (type == 0 || quantity <= 0)
			{
				continue;
			}

			int runeId = runeEnum.getIntValue(type);
			if (runeId > 0)
			{
				runes.add(new PlayerItems.SlotItem(runeId, quantity));
			}
		}
		return runes.isEmpty() ? null : runes;
	}

	/**
	 * The whole collection log was read after the player opened it.
	 */
	private void onCollectionLogRead(List<CollectionLogSnapshotEvent.Item> items, int obtainedSlots)
	{
		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null)
		{
			return;
		}

		postSync(new CollectionLogSnapshotEvent(common(localPlayer), items, obtainedSlots), SYNC_CLOGS_PATH);
	}

	/**
	 * Every completed combat task was read after the player opened the combat achievements interface.
	 */
	private void onCombatAchievementsRead(List<Integer> completedTaskIds, int points, String tier,
		List<CombatAchievementSnapshotEvent.TierProgress> tiers)
	{
		Player localPlayer = client.getLocalPlayer();
		if (localPlayer == null)
		{
			return;
		}

		postSync(new CombatAchievementSnapshotEvent(common(localPlayer), completedTaskIds, points, tier, tiers),
			SYNC_CAS_PATH);
	}

	/**
	 * An interface showing personal best times was read while syncing them: sends what it showed, and marks it done
	 * once the API has it, so one that failed to send is still to do.
	 */
	private void onPersonalBestRead(PersonalBestReader.Reading reading)
	{
		Player localPlayer = client.getLocalPlayer();
		// Without it the times can't be matched to an account: the name can change
		if (localPlayer == null || client.getAccountHash() == -1)
		{
			return;
		}

		PersonalBestBackfillEvent event = new PersonalBestBackfillEvent(common(localPlayer), reading.getBoard(),
			reading.getPage(), reading.getTimes());
		HttpUrl url = HttpUrl.get(PERSONAL_BEST_BACKFILL_URL);
		Request request = new Request.Builder()
			.url(url)
			.post(RequestBody.create(JSON, gson.toJson(event)))
			.build();
		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Failed to send personal bests to {}", url, e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (response)
				{
					if (!response.isSuccessful())
					{
						log.debug("Personal best POST to {} returned HTTP {}", url, response.code());
						return;
					}
				}
				clientThread.invoke(() -> onPersonalBestSent(reading));
			}
		});
	}

	private void onPersonalBestSent(PersonalBestReader.Reading reading)
	{
		if (reading.getBoard() == PersonalBestSync.Board.COLLECTION_LOG)
		{
			personalBestSync.onPageRead(reading.getPage(), !reading.getTimes().isEmpty());
		}
		else if (reading.getBoard() == PersonalBestSync.Board.FRACTURED_ARCHIVE)
		{
			personalBestSync.onArchiveTabRead(reading.getPage());
		}
		else
		{
			personalBestSync.onBoardRead(reading.getBoard());
		}
		savePersonalBestSync();
	}

	/**
	 * The personal best sync progress is kept per account, so it is loaded again when the account changes.
	 */
	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		clientThread.invokeLater(this::loadPersonalBestSync);
	}

	private void loadPersonalBestSync()
	{
		String json = configManager.getRSProfileConfiguration(PostiePeteConfig.GROUP, PERSONAL_BEST_SYNC_KEY);
		PersonalBestSync.Saved saved = null;
		try
		{
			saved = json != null ? gson.fromJson(json, PersonalBestSync.Saved.class) : null;
		}
		catch (JsonParseException e)
		{
			log.debug("Ignoring unreadable personal best sync progress", e);
		}
		personalBestSync.load(saved);
	}

	private void savePersonalBestSync()
	{
		configManager.setRSProfileConfiguration(PostiePeteConfig.GROUP, PERSONAL_BEST_SYNC_KEY,
			gson.toJson(personalBestSync.save()));
	}

	/**
	 * Captures the fields every event type shares, at the moment the event happens.
	 */
	private PostieEvent.Common common(Player localPlayer)
	{
		return new PostieEvent.Common(
			Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
			localPlayer.getName(),
			accountHash(),
			SpecialWorld.of(client.getWorldType()));
	}

	/**
	 * Keeps a kill or completion time for the loot that follows. A raid's completion time is kept for the raid's
	 * chest (raidChest), so other loot can't take it.
	 */
	private void setKillTime(LootEvent.KillTime killTime, int tick, String raidChest)
	{
		lastKillTime = killTime;
		lastKillTimeTick = tick;
		lastKillTimeRaid = raidChest;
	}

	/**
	 * The raid chest a kill time message, tags removed, is the completion time of, or null if it is not a raid's:
	 * e.g. "Theatre of Blood" for "Theatre of Blood completion time: ...", or "Fractured Archive" for "The
	 * Fractured Archive: Total completion time: ...".
	 */
	static String killTimeRaid(String message)
	{
		String raid = RaidTeams.chestName(message);
		if (raid == null && message.startsWith("The " + FracturedArchive.LOOT_SOURCE))
		{
			raid = FracturedArchive.LOOT_SOURCE;
		}
		return raid;
	}

	/**
	 * Returns the last reported duration if it is recent enough, and consumes it so it can't be attached to a
	 * later, unrelated event. A raid's completion time is only for its own chest (lootName): other loot gets
	 * none and leaves it, so e.g. the Patient Record Verzik drops to one player can't take the Theatre of Blood's
	 * time from its chest.
	 */
	private LootEvent.KillTime consumeKillTime(String lootName, int maxAgeTicks)
	{
		if (lastKillTimeRaid != null && !lastKillTimeRaid.equals(lootName))
		{
			return null;
		}
		LootEvent.KillTime killTime = null;
		if (lastKillTime != null && client.getTickCount() - lastKillTimeTick <= maxAgeTicks)
		{
			killTime = lastKillTime;
		}
		lastKillTime = null;
		lastKillTimeRaid = null;
		return killTime;
	}

	/**
	 * The duration of a {@link #KILL_DURATION_PATTERN} match, and whether it was a new personal best: only for
	 * "(new personal best)", so a time that ties the personal best is not a new one.
	 */
	static LootEvent.KillTime parseKillTime(Matcher matcher)
	{
		return new LootEvent.KillTime(parseDuration(matcher.group("time")), matcher.group("newpb") != null);
	}

	/**
	 * The raid's completion time in a raid's last room message, tags kept, or null if it has none. The Theatre of
	 * Blood's Verzik room and the Tombs of Amascut's Wardens end with it, after the room's own duration, which isn't
	 * the raid's time, so only the part from "completion time:" on is read.
	 */
	static LootEvent.KillTime completionTimeAfterRoom(String message)
	{
		int start = message.toLowerCase().indexOf(COMPLETION_TIME);
		if (start < 0)
		{
			return null;
		}
		Matcher matcher = KILL_DURATION_PATTERN.matcher(message);
		matcher.region(start, message.length());
		// So the pattern can still see a "total " in front, which marks the time it ignores
		matcher.useTransparentBounds(true);
		return matcher.lookingAt() ? parseKillTime(matcher) : null;
	}

	/**
	 * A duration that isn't a new personal best, or null if there is none.
	 */
	private static LootEvent.KillTime notNewPersonalBest(Double duration)
	{
		return duration != null ? new LootEvent.KillTime(duration, false) : null;
	}

	/**
	 * Parses "1:23", "1:23.40" or "1:02:03.40" into seconds.
	 */
	static double parseDuration(String duration)
	{
		String[] parts = duration.split(":");
		double seconds = 0;
		for (int i = 0; i < parts.length - 1; i++)
		{
			seconds = (seconds + Integer.parseInt(parts[i])) * 60;
		}
		return seconds + Double.parseDouble(parts[parts.length - 1]);
	}

	/**
	 * Converts a game tick count (0.6s each) to seconds, or null if no ticks were counted.
	 */
	private static Double ticksToSeconds(int ticks)
	{
		return ticks > 0 ? ticks * 6 / 10.0 : null;
	}

	/**
	 * Always uses the wiki real-time price, regardless of the player's "Use wiki item prices"
	 * setting, so values are comparable between players.
	 */
	private List<LootEvent.Drop> toDrops(Collection<ItemStack> items)
	{
		return items.stream()
			.map(item -> new LootEvent.Drop(
				item.getId(),
				itemManager.getItemComposition(item.getId()).getName(),
				item.getQuantity(),
				itemManager.getItemPriceWithSource(item.getId(), true)))
			.collect(Collectors.toList());
	}

	/**
	 * The logged-in account's hash as a string, or null if not logged in.
	 */
	private String accountHash()
	{
		long hash = client.getAccountHash();
		return hash == -1 ? null : Long.toString(hash);
	}

	/**
	 * The endpoint URLs from the comma-separated setting, in order and without duplicates. Blank entries are
	 * skipped, and invalid ones are logged and skipped.
	 */
	static List<HttpUrl> endpointUrls(String setting)
	{
		if (setting == null)
		{
			return Collections.emptyList();
		}

		Set<HttpUrl> urls = new LinkedHashSet<>();
		for (String part : setting.split(","))
		{
			String trimmed = part.trim();
			if (trimmed.isEmpty())
			{
				continue;
			}

			HttpUrl url = HttpUrl.parse(trimmed);
			if (url == null)
			{
				log.debug("Invalid endpoint URL: {}", trimmed);
				continue;
			}
			urls.add(url);
		}
		return new ArrayList<>(urls);
	}

	/**
	 * The endpoint URL setting for events from a world: null when that special world's events are off, its own URLs
	 * when set, otherwise the regular Endpoint URLs.
	 */
	static String endpointSetting(PostiePeteConfig config, SpecialWorld world)
	{
		if (world == null)
		{
			return config.endpointUrl();
		}
		if (!world.send(config))
		{
			return null;
		}
		String own = world.endpointUrl(config);
		return endpointUrls(own).isEmpty() ? config.endpointUrl() : own;
	}

	/**
	 * Whether events from the world the player is on now go anywhere. Client thread only.
	 */
	static boolean sendsFromCurrentWorld(PostiePeteConfig config, Client client)
	{
		return !endpointUrls(endpointSetting(config, SpecialWorld.of(client.getWorldType()))).isEmpty();
	}

	/**
	 * Where snapshots go: the path resolved against each endpoint URL, so it replaces the URL's last path segment
	 * (".../events" becomes ".../sync/cas"). The endpoint URL's query string is kept, e.g. for an API key.
	 */
	static List<HttpUrl> syncUrls(String setting, String path)
	{
		Set<HttpUrl> urls = new LinkedHashSet<>();
		for (HttpUrl endpoint : endpointUrls(setting))
		{
			HttpUrl resolved = endpoint.resolve(path);
			if (resolved != null)
			{
				urls.add(resolved.newBuilder().encodedQuery(endpoint.encodedQuery()).build());
			}
		}
		return new ArrayList<>(urls);
	}

	/**
	 * Sends a snapshot to its sync path next to each endpoint URL, instead of to the endpoint URLs themselves.
	 */
	private void postSync(PostieEvent snapshot, String path)
	{
		List<HttpUrl> urls = syncUrls(endpointSetting(config, SpecialWorld.fromKey(snapshot.worldType)), path);
		if (urls.isEmpty())
		{
			return;
		}

		String json = gson.toJson(snapshot);
		for (HttpUrl url : urls)
		{
			post(url, json);
		}
	}

	private void postEvent(PostieEvent event)
	{
		List<HttpUrl> urls = endpointUrls(endpointSetting(config, SpecialWorld.fromKey(event.worldType)));
		if (urls.isEmpty())
		{
			return;
		}

		String json = gson.toJson(event);
		for (HttpUrl url : urls)
		{
			post(url, json);
		}
	}

	private void post(HttpUrl url, String json)
	{
		Request request = new Request.Builder()
			.url(url)
			.post(RequestBody.create(JSON, json))
			.build();

		okHttpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Failed to send event to {}", url, e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (response)
				{
					if (!response.isSuccessful())
					{
						log.debug("Event POST to {} returned HTTP {}", url, response.code());
					}

					String body = response.peekBody(MAX_RESPONSE_BODY_BYTES).string();
					String minVersion = outdatedPluginMinVersion(gson, body);
					if (minVersion != null)
					{
						log.debug("{} wants plugin version {}, this is {}", url, minVersion, VERSION);
						warnOutdated(url.host());
					}

					if (response.isSuccessful() && config.showPopups())
					{
						EventPopup.Parsed popups = EventPopup.fromResponse(gson, body);
						if (!popups.popups.isEmpty() || !popups.warnings.isEmpty())
						{
							deliverPopups(popups.popups, popups.warnings, Delivery.ENDPOINT);
						}
					}
				}
				catch (IOException e)
				{
					log.debug("Failed to read the response from {}", url, e);
				}
			}
		});
	}

	/**
	 * The plugin version an endpoint's response asks for, if it says this one is outdated: "?" when it doesn't
	 * say which. Null for any other response, including bodies that aren't JSON.
	 */
	static String outdatedPluginMinVersion(Gson gson, String body)
	{
		OutdatedPluginResponse response;
		try
		{
			response = gson.fromJson(body, OutdatedPluginResponse.class);
		}
		catch (JsonParseException e)
		{
			return null;
		}
		if (response == null || !OUTDATED_PLUGIN_ERROR.equals(response.error))
		{
			return null;
		}
		return response.minPluginVersion != null ? response.minPluginVersion : "?";
	}

	/**
	 * Tells the player once per endpoint host per session. The wording is the plugin's own, never the server's,
	 * since endpoints are set by the player and could be anyone's.
	 */
	private void warnOutdated(String host)
	{
		if (!outdatedHostsWarned.add(host))
		{
			return;
		}
		clientThread.invokeLater(() -> client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
			"Postie Pete is out of date for " + host + ". Restart RuneLite or update it from Plugin Hub.", null));
	}

	/**
	 * The body an endpoint answers with when it wants a newer plugin, e.g.
	 * {"error":"outdated_plugin","minPluginVersion":"0.4.0"}.
	 */
	static class OutdatedPluginResponse
	{
		String error;
		String minPluginVersion;
	}

	@Provides
	PostiePeteConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(PostiePeteConfig.class);
	}
}
