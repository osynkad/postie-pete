package com.postiepete;

import java.util.Set;
import net.runelite.api.WorldType;

/**
 * Temporary game modes and other worlds whose progress isn't the account's normal progress. Their events are only
 * sent when the player turns them on, and can go to their own endpoint URLs instead of the regular ones.
 */
enum SpecialWorld
{
	HARDCORE("hardcore"),
	LEAGUES("leagues"),
	DEADMAN("deadman"),
	FRESH_START("fresh_start"),
	// Beta, tournament and quest speedrunning worlds
	OTHER("other");

	/**
	 * Sent as the events' worldType.
	 */
	final String key;

	SpecialWorld(String key)
	{
		this.key = key;
	}

	/**
	 * The special world these world types make, or null for a normal world. PvP, high risk, skill total, minigame
	 * worlds and so on are normal: the account's own progress is played there.
	 */
	static SpecialWorld of(Set<WorldType> types)
	{
		if (types == null)
		{
			return null;
		}
		// First, so a beta or tournament world of a game mode isn't taken for the real thing
		if (types.contains(WorldType.BETA_WORLD) || types.contains(WorldType.NOSAVE_MODE)
			|| types.contains(WorldType.TOURNAMENT_WORLD) || types.contains(WorldType.QUEST_SPEEDRUNNING))
		{
			return OTHER;
		}
		// Seasonal deadman is seasonal too
		if (types.contains(WorldType.DEADMAN))
		{
			return DEADMAN;
		}
		if (types.contains(WorldType.SEASONAL))
		{
			return LEAGUES;
		}
		if (types.contains(WorldType.FRESH_START_WORLD))
		{
			return FRESH_START;
		}
		if (types.contains(WorldType.HARDCORE_MAIN))
		{
			return HARDCORE;
		}
		return null;
	}

	/**
	 * The special world an event's worldType names, or null for a normal world ("normal").
	 */
	static SpecialWorld fromKey(String key)
	{
		for (SpecialWorld world : values())
		{
			if (world.key.equals(key))
			{
				return world;
			}
		}
		return null;
	}

	boolean send(PostiePeteConfig config)
	{
		switch (this)
		{
			case HARDCORE:
				return config.sendHardcore();
			case LEAGUES:
				return config.sendLeagues();
			case DEADMAN:
				return config.sendDeadman();
			case FRESH_START:
				return config.sendFreshStart();
			default:
				return config.sendOtherSpecial();
		}
	}

	String endpointUrl(PostiePeteConfig config)
	{
		switch (this)
		{
			case HARDCORE:
				return config.hardcoreEndpointUrl();
			case LEAGUES:
				return config.leaguesEndpointUrl();
			case DEADMAN:
				return config.deadmanEndpointUrl();
			case FRESH_START:
				return config.freshStartEndpointUrl();
			default:
				return config.otherSpecialEndpointUrl();
		}
	}
}
