package com.postiepete;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class PersonalBestSyncTest
{
	@Test
	public void readsTheFirstTimeInAText()
	{
		assertEquals(46.8, PersonalBestSync.seconds("Personal Best: 0:46.80"), 1e-9);
		assertEquals(3723.4, PersonalBestSync.seconds("1:02:03.40"), 1e-9);
		assertEquals(45.0, PersonalBestSync.seconds("0:45"), 1e-9);
	}

	@Test
	public void killCountsAndDashesAreNotTimes()
	{
		assertNull(PersonalBestSync.seconds("Zulrah kills: 1,234"));
		assertNull(PersonalBestSync.seconds("Obtained: 5/10"));
		assertNull(PersonalBestSync.seconds("-"));
	}

	@Test
	public void readsTheAdventureLogCountersByBossAndTeamSize()
	{
		List<PersonalBestSync.Time> times = PersonalBestReader.adventureLogTimes(Arrays.asList(
			"Zulrah", "Kill count: 500", "Fastest kill: 0:58.20", "",
			"Theatre of Blood", "Kill count: 20", "Fastest run - (Team size: 4 players): 17:30.00",
			"Fastest Room time - (Team size: 4 players): 2:01.20",
			"Fastest Overall time - (Team size: 4 players): 17:45.00", ""));
		assertEquals(Arrays.asList(
			new PersonalBestSync.Time("Zulrah", null, 58.2),
			new PersonalBestSync.Time("Theatre of Blood", "4 players", 1050.0),
			new PersonalBestSync.Time("Theatre of Blood", "Room time, 4 players", 121.2),
			new PersonalBestSync.Time("Theatre of Blood", "Overall time, 4 players", 1065.0)), times);
	}

	@Test
	public void countsTheExpectedPagesAndPointsToTheNext()
	{
		PersonalBestSync sync = new PersonalBestSync();
		int all = PersonalBestSync.COLLECTION_LOG_BOSSES.size();
		assertEquals(all, sync.clogExpected());
		assertEquals(PersonalBestSync.COLLECTION_LOG_BOSSES.get(0), sync.nextClogPage());

		// "Gauntlet" and "The Gauntlet" are the same page
		sync.onPageRead("Gauntlet", true);
		assertEquals(1, sync.clogRead());
		assertEquals(all, sync.clogExpected());
		assertFalse(sync.isPending("The Gauntlet"));
		assertTrue(sync.isPending("Zulrah"));

		// A listed page without a time isn't counted, an unlisted page with one is
		sync.onPageRead("Zulrah", false);
		sync.onPageRead("Cerberus", true);
		assertEquals(all, sync.clogExpected());
		assertEquals(2, sync.clogRead());
		assertFalse(sync.isPending("Zulrah"));
		assertEquals(PersonalBestSync.PageStatus.NO_TIME, sync.status("Zulrah"));
	}

	@Test
	public void onlyCountsPagesTheCollectionLogHas()
	{
		PersonalBestSync sync = new PersonalBestSync();
		sync.setClogEntries(Arrays.asList("Vorkath", "Zulrah", "Kraken"));
		assertEquals(2, sync.clogExpected());
		assertEquals("Vorkath", sync.nextClogPage());
		assertFalse(sync.isPending("Kraken"));
	}

	@Test
	public void completeOnceEveryPageAndBoardIsRead()
	{
		PersonalBestSync sync = new PersonalBestSync();
		sync.setClogEntries(Arrays.asList("Zulrah"));
		sync.onPageRead("Zulrah", true);
		assertNull(sync.nextClogPage());
		assertFalse(sync.isComplete());
		sync.onBoardRead(PersonalBestSync.Board.HOUSE_COUNTERS);
		sync.onBoardRead(PersonalBestSync.Board.DOOM_SCOREBOARD);
		assertEquals("Overall", sync.nextArchiveTab());
		PersonalBestSync.ARCHIVE_TABS.forEach(sync::onArchiveTabRead);
		assertEquals(PersonalBestSync.ARCHIVE_TABS.size(), sync.archiveRead());
		assertTrue(sync.isComplete());

		// A tab that isn't listed adds to the count
		sync.onArchiveTabRead("Some New Boss");
		assertEquals(PersonalBestSync.ARCHIVE_TABS.size() + 1, sync.archiveExpected());
	}

	@Test
	public void readsAFracturedArchiveTabsPersonalColumn()
	{
		// The Bork tab's cells in the order the game creates them (seen in game)
		PersonalBestReader.ArchiveTab tab = PersonalBestReader.archiveTab(Arrays.asList(
			"Bork", "Personal", "Global", "Global Today", "World Today",
			"Attempts", "Completions", "Completions (Practice)", "Deaths", "Completion Time",
			"1 Player", "2 Player", "3 Player", "4 Player", "5 Player", "6 Player", "7 Player", "8 Player",
			"248", "2,546,809", "23,158", "202",
			"204", "2,181,952", "21,103", "173",
			"0",
			"56", "1,798,596", "7,660", "59",
			"-", "2:34.80", "3:03.60", "-",
			"1:45.00", "1:17.40", "1:22.80", "1:27.00",
			"1:50.40", "1:17.40", "1:22.20", "1:30.00",
			"-", "1:13.80", "1:19.80", "1:35.40",
			"-", "1:16.80", "1:21.00", "-",
			"-", "1:17.40", "1:22.20", "-",
			"-", "1:18.60", "1:29.40", "-",
			"-", "1:09.60", "1:46.20", "-",
			"Alliance Log"));
		assertEquals("Bork", tab.getName());
		assertEquals(Arrays.asList(
			new PersonalBestSync.Time("Bork", "2 Player", 105.0),
			new PersonalBestSync.Time("Bork", "3 Player", 110.4)), tab.getTimes());

		// Still loading: the labels are there but not every row's cells
		assertNull(PersonalBestReader.archiveTab(Arrays.asList("Alliance Log", "Loading...")));
		assertNull(PersonalBestReader.archiveTab(Arrays.asList(
			"Bork", "Personal", "Global", "Global Today", "World Today", "1 Player", "2 Player", "-", "2:34.80")));
	}

	@Test
	public void keepsItsProgressThroughASave()
	{
		PersonalBestSync sync = new PersonalBestSync();
		sync.onPageRead("Cerberus", true);
		sync.onPageRead("Zulrah", false);
		sync.onBoardRead(PersonalBestSync.Board.DOOM_SCOREBOARD);

		PersonalBestSync loaded = new PersonalBestSync();
		loaded.load(sync.save());
		assertEquals(PersonalBestSync.PageStatus.READ, loaded.status("Cerberus"));
		assertEquals(PersonalBestSync.PageStatus.NO_TIME, loaded.status("Zulrah"));
		assertTrue(loaded.isRead(PersonalBestSync.Board.DOOM_SCOREBOARD));
		assertEquals(sync.clogExpected(), loaded.clogExpected());

		loaded.load(null);
		assertNull(loaded.status("Cerberus"));
	}
}
