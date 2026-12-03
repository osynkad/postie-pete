package com.postiepete;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

@ConfigGroup(PostiePeteConfig.GROUP)
public interface PostiePeteConfig extends Config
{
	String GROUP = "postiepete";

	String SEND_LOOT_KEY = "sendLoot";

	@ConfigSection(
		name = "Loot",
		description = "NPC drops, raid and reward chests, clue caskets etc.",
		position = 2,
		closedByDefault = true
	)
	String lootSection = "loot";

	@ConfigSection(
		name = "Collection log",
		description = "New items added to your collection log",
		position = 3,
		closedByDefault = true
	)
	String collectionLogSection = "collectionLog";

	@ConfigSection(
		name = "Combat achievements",
		description = "Completed combat tasks",
		position = 4,
		closedByDefault = true
	)
	String combatAchievementSection = "combatAchievement";

	String SHOW_POPUPS_KEY = "showPopups";
	String POPUP_STYLE_KEY = "popupStyle";
	String POPUP_CELEBRATION_KEY = "popupCelebration";
	String POPUP_FRAME_KEY = "popupFrame";

	// DEBUG ONLY: in-game test of event popup payloads
	String TEST_TOAST_KEY = "testToast";
	String TEST_PAYLOAD_KEY = "testPayload";
	String TEST_PAYLOAD_DEFAULT = "{\n"
		+ "  \"title\": {\n"
		+ "    \"text\": \"Postie Pete\"\n"
		+ "  },\n"
		+ "  \"main\": \"Only a title and a main line\"\n"
		+ "}";

	enum ToastFrame
	{
		GAME_SPRITES("Game sprites"),
		PLAIN("Plain");

		private final String label;

		ToastFrame(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	enum Celebration
	{
		FULL("Full"),
		SUBTLE("Subtle"),
		OFF("Off");

		private final String label;

		Celebration(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	enum ToastStyle
	{
		B1_TOAST("Toast"),
		P2_MEDALLION("Medallion");

		private final String label;

		ToastStyle(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigSection(
		name = "Popups",
		description = "Popups your endpoints send back when an event counts towards something, e.g. a bingo tile",
		position = 5,
		closedByDefault = true
	)
	String popupSection = "popups";

	@ConfigItem(
		keyName = SHOW_POPUPS_KEY,
		name = "Show popups",
		description = "Show the popups your endpoints send back",
		section = popupSection,
		position = 0
	)
	default boolean showPopups()
	{
		return true;
	}

	@ConfigItem(
		keyName = POPUP_STYLE_KEY,
		name = "Style",
		description = "Toast: a card with the item, text and progress. Medallion: a round badge with a progress ring."
			+ " Hold Alt and drag a popup to move it.",
		section = popupSection,
		position = 1
	)
	default ToastStyle popupStyle()
	{
		return ToastStyle.B1_TOAST;
	}

	@ConfigItem(
		keyName = POPUP_CELEBRATION_KEY,
		name = "Celebration",
		description = "When a goal completes. Full: slow last fill, a short freeze, glowing item, foil shine and the"
			+ " completion line. Subtle: glowing item, foil shine and the completion line. Off: the bar just turns"
			+ " green.",
		section = popupSection,
		position = 2
	)
	default Celebration popupCelebration()
	{
		return Celebration.FULL;
	}

	@ConfigItem(
		keyName = POPUP_FRAME_KEY,
		name = "Frame",
		description = "Game sprites: the game's own borders and background, which follow your resource pack."
			+ " Plain: flat colours, the same with any resource pack.",
		section = popupSection,
		position = 3
	)
	default ToastFrame popupFrame()
	{
		return ToastFrame.GAME_SPRITES;
	}

	@ConfigSection(
		name = "Popups test",
		description = "For testing: paste a popup payload and see how it looks in game",
		position = 6,
		closedByDefault = true
	)
	String popupTestSection = "popupTest";

	@ConfigItem(
		keyName = TEST_PAYLOAD_KEY,
		name = "Payload",
		description = "A popup as JSON, an array of them, or a whole endpoint response with a \"popups\" array",
		section = popupTestSection,
		position = 0
	)
	default String testPayload()
	{
		return TEST_PAYLOAD_DEFAULT;
	}

	@ConfigItem(
		keyName = TEST_TOAST_KEY,
		name = "Send popup",
		description = "Tick or untick to show the Payload. Problems with the payload are listed in the chat box."
			+ " Hover a popup to keep it up.",
		section = popupTestSection,
		position = 1
	)
	default boolean testToast()
	{
		return false;
	}

	@ConfigItem(
		keyName = "endpointUrl",
		name = "Endpoint URLs",
		description = "Full URLs that events are POSTed to, separated by commas, e.g. http://localhost:3000/events",
		position = 0
	)
	default String endpointUrl()
	{
		return "";
	}

	@ConfigSection(
		name = "Special worlds",
		description = "Temporary game modes and special worlds. Their events aren't sent unless turned on here.",
		position = 7,
		closedByDefault = true
	)
	String specialWorldSection = "specialWorlds";

	@ConfigItem(
		keyName = "sendHardcore",
		name = "Send hardcore events",
		description = "Send events from hardcore worlds",
		section = specialWorldSection,
		position = 0
	)
	default boolean sendHardcore()
	{
		return false;
	}

	@ConfigItem(
		keyName = "hardcoreEndpointUrl",
		name = "Hardcore endpoint URL override",
		description = "Where hardcore world events go instead of the regular Endpoint URLs",
		section = specialWorldSection,
		position = 1
	)
	default String hardcoreEndpointUrl()
	{
		return "";
	}

	@ConfigItem(
		keyName = "sendLeagues",
		name = "Send leagues events",
		description = "Send events from leagues worlds",
		section = specialWorldSection,
		position = 2
	)
	default boolean sendLeagues()
	{
		return false;
	}

	@ConfigItem(
		keyName = "leaguesEndpointUrl",
		name = "Leagues endpoint URL override",
		description = "Where leagues events go instead of the regular Endpoint URLs",
		section = specialWorldSection,
		position = 3
	)
	default String leaguesEndpointUrl()
	{
		return "";
	}

	@ConfigItem(
		keyName = "sendDeadman",
		name = "Send deadman events",
		description = "Send events from deadman worlds, seasonal deadman included",
		section = specialWorldSection,
		position = 4
	)
	default boolean sendDeadman()
	{
		return false;
	}

	@ConfigItem(
		keyName = "deadmanEndpointUrl",
		name = "Deadman endpoint URL override",
		description = "Where deadman events go instead of the regular Endpoint URLs",
		section = specialWorldSection,
		position = 5
	)
	default String deadmanEndpointUrl()
	{
		return "";
	}

	@ConfigItem(
		keyName = "sendFreshStart",
		name = "Send fresh start events",
		description = "Send events from fresh start worlds",
		section = specialWorldSection,
		position = 6
	)
	default boolean sendFreshStart()
	{
		return false;
	}

	@ConfigItem(
		keyName = "freshStartEndpointUrl",
		name = "Fresh start endpoint URL override",
		description = "Where fresh start world events go instead of the regular Endpoint URLs",
		section = specialWorldSection,
		position = 7
	)
	default String freshStartEndpointUrl()
	{
		return "";
	}

	@ConfigItem(
		keyName = "sendOtherSpecial",
		name = "Send other special events",
		description = "Send events from beta, tournament and quest speedrunning worlds",
		section = specialWorldSection,
		position = 8
	)
	default boolean sendOtherSpecial()
	{
		return false;
	}

	@ConfigItem(
		keyName = "otherSpecialEndpointUrl",
		name = "Other special endpoint URL override",
		description = "Where beta, tournament and quest speedrunning world events go instead of the regular Endpoint"
			+ " URLs",
		section = specialWorldSection,
		position = 9
	)
	default String otherSpecialEndpointUrl()
	{
		return "";
	}

	@ConfigItem(
		keyName = SEND_LOOT_KEY,
		name = "Send event",
		description = "Send a loot event when you receive loot. Needs RuneLite's Loot Tracker plugin turned on.",
		section = lootSection,
		position = 0
	)
	default boolean sendLoot()
	{
		return true;
	}

	@ConfigItem(
		keyName = "sendGear",
		name = "Send gear",
		description = "Send your equipment, inventory, rune pouch and quiver from the start of the trip with boss kills",
		section = lootSection,
		position = 1
	)
	default boolean sendGear()
	{
		return true;
	}

	@ConfigItem(
		keyName = "sendCollectionLog",
		name = "Send event",
		description = "Send a collection log event when a new item is added to your collection log",
		section = collectionLogSection,
		position = 0
	)
	default boolean sendCollectionLog()
	{
		return true;
	}

	@ConfigItem(
		keyName = "syncCollectionLog",
		name = "Send full log when opened",
		description = "Send every item in your collection log each time you open it in game. When off, the plugin"
			+ " leaves the collection log alone.",
		section = collectionLogSection,
		position = 1
	)
	default boolean syncCollectionLog()
	{
		return true;
	}

	String SYNC_PERSONAL_BESTS_KEY = "syncPersonalBests";

	@ConfigSection(
		name = "Personal bests",
		description = "Personal best times the game shows in its interfaces",
		position = 8,
		closedByDefault = true
	)
	String personalBestSection = "personalBests";

	@ConfigItem(
		keyName = SYNC_PERSONAL_BESTS_KEY,
		name = "Sync personal bests",
		description = "Shows a guide to the interfaces that show your personal best times, and sends the times from"
			+ " each one you open. Turn it on to start over.",
		section = personalBestSection,
		position = 0
	)
	default boolean syncPersonalBests()
	{
		return false;
	}

	@ConfigItem(
		keyName = "sendCombatAchievement",
		name = "Send event",
		description = "Send a combat achievement event when you complete a combat task",
		section = combatAchievementSection,
		position = 0
	)
	default boolean sendCombatAchievement()
	{
		return true;
	}

	@ConfigItem(
		keyName = "syncCombatAchievements",
		name = "Send all tasks when opened",
		description = "Send every combat task you have completed, with your points and tier progress, each time you"
			+ " open the combat achievements interface in game",
		section = combatAchievementSection,
		position = 1
	)
	default boolean syncCombatAchievements()
	{
		return true;
	}
}
