package com.postiepete;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.util.EnumSet;
import net.runelite.api.WorldType;
import org.junit.Test;

public class SpecialWorldTest
{
	private static final String REGULAR = "https://example.com/events";
	private static final String SPECIAL = "http://localhost:8000/special-events";

	@Test
	public void normalWorldsAreNotSpecial()
	{
		assertNull(SpecialWorld.of(EnumSet.noneOf(WorldType.class)));
		assertNull(SpecialWorld.of(EnumSet.of(WorldType.MEMBERS)));
		assertNull(SpecialWorld.of(EnumSet.of(WorldType.MEMBERS, WorldType.PVP, WorldType.HIGH_RISK)));
		assertNull(SpecialWorld.of(EnumSet.of(WorldType.MEMBERS, WorldType.SKILL_TOTAL)));
		assertNull(SpecialWorld.of(EnumSet.of(WorldType.MEMBERS, WorldType.LAST_MAN_STANDING)));
		assertNull(SpecialWorld.of(null));
	}

	@Test
	public void specialWorldTypes()
	{
		assertEquals(SpecialWorld.HARDCORE, SpecialWorld.of(EnumSet.of(WorldType.MEMBERS, WorldType.HARDCORE_MAIN)));
		assertEquals(SpecialWorld.LEAGUES, SpecialWorld.of(EnumSet.of(WorldType.MEMBERS, WorldType.SEASONAL)));
		assertEquals(SpecialWorld.DEADMAN, SpecialWorld.of(EnumSet.of(WorldType.MEMBERS, WorldType.DEADMAN)));
		assertEquals(SpecialWorld.FRESH_START, SpecialWorld.of(EnumSet.of(WorldType.FRESH_START_WORLD)));
		assertEquals(SpecialWorld.OTHER, SpecialWorld.of(EnumSet.of(WorldType.BETA_WORLD)));
		assertEquals(SpecialWorld.OTHER, SpecialWorld.of(EnumSet.of(WorldType.TOURNAMENT_WORLD)));
		assertEquals(SpecialWorld.OTHER, SpecialWorld.of(EnumSet.of(WorldType.QUEST_SPEEDRUNNING)));
	}

	@Test
	public void seasonalDeadmanIsDeadman()
	{
		assertEquals(SpecialWorld.DEADMAN, SpecialWorld.of(EnumSet.of(WorldType.DEADMAN, WorldType.SEASONAL)));
	}

	@Test
	public void betaOfAGameModeIsOther()
	{
		assertEquals(SpecialWorld.OTHER, SpecialWorld.of(EnumSet.of(WorldType.SEASONAL, WorldType.BETA_WORLD)));
		assertEquals(SpecialWorld.OTHER, SpecialWorld.of(EnumSet.of(WorldType.SEASONAL, WorldType.NOSAVE_MODE)));
	}

	@Test
	public void keysRoundTrip()
	{
		for (SpecialWorld world : SpecialWorld.values())
		{
			assertEquals(world, SpecialWorld.fromKey(world.key));
		}
		assertNull(SpecialWorld.fromKey(PostieEvent.NORMAL_WORLD));
		assertNull(SpecialWorld.fromKey(null));
		assertNull(SpecialWorld.fromKey("unknown"));
	}

	@Test
	public void normalWorldsUseTheRegularUrls()
	{
		assertEquals(REGULAR, PostiePetePlugin.endpointSetting(config(false, SPECIAL), null));
	}

	@Test
	public void specialWorldsSendNothingByDefault()
	{
		PostiePeteConfig defaults = new PostiePeteConfig()
		{
			@Override
			public String endpointUrl()
			{
				return REGULAR;
			}
		};
		for (SpecialWorld world : SpecialWorld.values())
		{
			assertNull(world.name(), PostiePetePlugin.endpointSetting(defaults, world));
		}
	}

	@Test
	public void turnedOffSpecialWorldSendsNothingEvenWithItsOwnUrl()
	{
		assertNull(PostiePetePlugin.endpointSetting(config(false, SPECIAL), SpecialWorld.LEAGUES));
	}

	@Test
	public void turnedOnSpecialWorldUsesItsOwnUrl()
	{
		assertEquals(SPECIAL, PostiePetePlugin.endpointSetting(config(true, SPECIAL), SpecialWorld.LEAGUES));
	}

	@Test
	public void turnedOnSpecialWorldWithoutItsOwnUrlUsesTheRegularUrls()
	{
		assertEquals(REGULAR, PostiePetePlugin.endpointSetting(config(true, ""), SpecialWorld.LEAGUES));
		assertEquals(REGULAR, PostiePetePlugin.endpointSetting(config(true, " , "), SpecialWorld.LEAGUES));
	}

	@Test
	public void eventsCarryTheirWorldType()
	{
		Gson gson = new GsonBuilder().serializeNulls().create();
		JsonObject leagues = gson.toJsonTree(new CollectionLogEvent(
			new PostieEvent.Common("2026-11-12T20:35:00Z", "ExamplePlayer", "1", SpecialWorld.LEAGUES),
			"Abyssal whip", 4151)).getAsJsonObject();
		assertEquals("leagues", leagues.get("worldType").getAsString());

		JsonObject normal = gson.toJsonTree(new CollectionLogEvent(
			new PostieEvent.Common("2026-11-12T20:35:00Z", "ExamplePlayer", "1", null),
			"Abyssal whip", 4151)).getAsJsonObject();
		assertEquals("normal", normal.get("worldType").getAsString());
	}

	/**
	 * Regular Endpoint URLs set, with leagues turned on or off and given its own URL setting.
	 */
	private static PostiePeteConfig config(boolean sendLeagues, String leaguesUrl)
	{
		return new PostiePeteConfig()
		{
			@Override
			public String endpointUrl()
			{
				return REGULAR;
			}

			@Override
			public boolean sendLeagues()
			{
				return sendLeagues;
			}

			@Override
			public String leaguesEndpointUrl()
			{
				return leaguesUrl;
			}
		};
	}
}
