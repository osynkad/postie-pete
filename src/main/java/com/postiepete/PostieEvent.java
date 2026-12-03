package com.postiepete;

import lombok.Value;

/**
 * Fields shared by every event sent to the API. Each event type adds its own fields in a
 * subclass, so a payload only contains the fields that apply to its type.
 */
abstract class PostieEvent
{
	static final String LOOT = "loot";
	static final String COLLECTION_LOG = "collection_log";
	static final String COMBAT_ACHIEVEMENT = "combat_achievement";
	static final String COLLECTION_LOG_SNAPSHOT = "collection_log_snapshot";
	static final String COMBAT_ACHIEVEMENT_SNAPSHOT = "combat_achievement_snapshot";
	static final String PERSONAL_BEST_BACKFILL = "personal_best_backfill";

	/**
	 * The worldType of events from worlds that aren't a {@link SpecialWorld}.
	 */
	static final String NORMAL_WORLD = "normal";

	/**
	 * "loot", "collection_log", "collection_log_snapshot", "combat_achievement" or
	 * "combat_achievement_snapshot".
	 */
	final String eventType;
	final String timestamp;
	final String rsn;

	/**
	 * RuneLite account hash: stable per account, unaffected by name changes. Sent as a
	 * string because it is a 64-bit value that JavaScript numbers can't represent exactly.
	 */
	final String accountHash;

	/**
	 * The plugin release that sent the event, so a receiver can tell which payload format it is in.
	 */
	final String pluginVersion;

	/**
	 * The temporary game mode or special world the event happened on, e.g. "leagues", or "normal" on a normal world.
	 */
	final String worldType;

	PostieEvent(String eventType, Common common)
	{
		this.pluginVersion = PostiePetePlugin.VERSION;
		this.eventType = eventType;
		this.timestamp = common.timestamp;
		this.rsn = common.rsn;
		this.accountHash = common.accountHash;
		this.worldType = common.world == null ? NORMAL_WORLD : common.world.key;
	}

	/**
	 * The shared fields, captured once when an event happens and passed to the event's constructor.
	 */
	@Value
	static class Common
	{
		String timestamp;
		String rsn;
		String accountHash;
		SpecialWorld world;
	}
}
