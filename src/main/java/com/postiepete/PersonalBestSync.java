package com.postiepete;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Value;

/**
 * How far the player has got syncing their personal bests: which collection log boss pages, and which of the other
 * boards that show personal best times, have been read. Client thread only.
 */
class PersonalBestSync
{
	/**
	 * The interfaces personal best times are read from. Each reading is sent as one request.
	 */
	enum Board
	{
		COLLECTION_LOG("collection_log"),
		HOUSE_COUNTERS("adventure_log_counters"),
		DOOM_SCOREBOARD("doom_scoreboard"),
		FRACTURED_ARCHIVE("fractured_archive_board");

		final String key;

		Board(String key)
		{
			this.key = key;
		}
	}

	enum PageStatus
	{
		// The page showed at least one time
		READ,
		// The page was opened but showed no time
		NO_TIME
	}

	/**
	 * The collection log boss pages expected to show a personal best time (seen in game: Sarachnis, Scurrius, Zalcano,
	 * Wintertodt, the Fight Caves, the Inferno and Moons of Peril show none). Matched without case and without a leading
	 * "The", so "The Gauntlet" and "Gauntlet" are the same page. Pages that turn out to show none are dropped from the
	 * count, and pages that show one but aren't listed are added to it.
	 */
	static final List<String> COLLECTION_LOG_BOSSES = List.of(
		"Alchemical Hydra",
		"Amoxliatl",
		"Araxxor",
		"Brutus",
		"Doom of Mokhaiotl",
		"Duke Sucellus",
		"Fortis Colosseum",
		"The Gauntlet",
		"Grotesque Guardians",
		"Hespori",
		"The Hueycoatl",
		"The Leviathan",
		"Maggot King",
		"Nex",
		"The Nightmare",
		"Phantom Muspah",
		"Royal Titans",
		"Shellbane Gryphon",
		"Tempoross",
		"Vardorvis",
		"Vorkath",
		"The Whisperer",
		"Yama",
		"Zulrah");

	/**
	 * The Fractured Archive board's tabs: the whole raid, then each boss. Each shows a personal best per team size.
	 * Tabs read that aren't listed are added to the count.
	 */
	static final List<String> ARCHIVE_TABS = List.of(
		"Overall",
		"Archive Guardian",
		"Dreadnoth",
		"Xarth",
		"The Dagon'hai",
		"Ezekiel",
		"Moia",
		"Bork",
		"Ocellus");

	// "1:23", "1:23.40" or "1:02:03.40", not part of a longer number
	private static final Pattern TIME = Pattern.compile("(?<![\\d:.])(?:\\d{1,2}:)?\\d{1,2}:\\d{2}(?:\\.\\d{1,2})?(?![\\d:])");

	/**
	 * A personal best: the boss or activity, the team size or level it's for (null when there's only one), and the
	 * time.
	 */
	@Value
	static class Time
	{
		String name;
		String scale;
		double seconds;
	}

	// Normalised page name -> status, and the page's name as it was shown
	private final Map<String, PageStatus> pages = new LinkedHashMap<>();
	private final Map<String, String> pageNames = new LinkedHashMap<>();
	private final Set<Board> boardsRead = EnumSet.noneOf(Board.class);

	// Normalised Fractured Archive tab -> the tab's name as it was shown
	private final Map<String, String> archiveTabs = new LinkedHashMap<>();

	// The boss pages the collection log lists, once seen. Empty until then, so every expected page counts.
	private Set<String> clogEntries = Collections.emptySet();

	// expected(), worked out again after each change, since the overlay asks for it every frame
	private Map<String, String> expectedCache;

	void reset()
	{
		pages.clear();
		expectedCache = null;
		pageNames.clear();
		boardsRead.clear();
		archiveTabs.clear();
	}

	void onArchiveTabRead(String tab)
	{
		archiveTabs.put(normalise(tab), tab);
	}

	int archiveRead()
	{
		return archiveTabs.size();
	}

	/**
	 * The listed tabs, and any others that were read.
	 */
	int archiveExpected()
	{
		Set<String> tabs = new LinkedHashSet<>(archiveTabs.keySet());
		for (String tab : ARCHIVE_TABS)
		{
			tabs.add(normalise(tab));
		}
		return tabs.size();
	}

	/**
	 * The next Fractured Archive tab to open, or null when all have been.
	 */
	String nextArchiveTab()
	{
		for (String tab : ARCHIVE_TABS)
		{
			if (!archiveTabs.containsKey(normalise(tab)))
			{
				return tab;
			}
		}
		return null;
	}

	void onPageRead(String page, boolean hasTime)
	{
		pages.put(normalise(page), hasTime ? PageStatus.READ : PageStatus.NO_TIME);
		pageNames.put(normalise(page), page);
		expectedCache = null;
	}

	void onBoardRead(Board board)
	{
		boardsRead.add(board);
	}

	boolean isRead(Board board)
	{
		return boardsRead.contains(board);
	}

	/**
	 * The boss pages the collection log lists, as shown (colour tags removed).
	 */
	void setClogEntries(List<String> entries)
	{
		Set<String> normalised = new LinkedHashSet<>();
		for (String entry : entries)
		{
			normalised.add(normalise(entry));
		}
		clogEntries = normalised;
		expectedCache = null;
	}

	/**
	 * The status of a collection log page, or null if it hasn't been opened.
	 */
	PageStatus status(String page)
	{
		return pages.get(normalise(page));
	}

	/**
	 * Whether a collection log page still has to be opened: it's expected to show a time and hasn't been opened.
	 */
	boolean isPending(String page)
	{
		String key = normalise(page);
		return !pages.containsKey(key) && expected().containsKey(key);
	}

	/**
	 * The pages that show, or are expected to show, a time: normalised name -> name to show.
	 */
	private Map<String, String> expected()
	{
		if (expectedCache != null)
		{
			return expectedCache;
		}
		Map<String, String> expected = new LinkedHashMap<>();
		for (String boss : COLLECTION_LOG_BOSSES)
		{
			String key = normalise(boss);
			if (clogEntries.isEmpty() || clogEntries.contains(key))
			{
				expected.put(key, boss);
			}
		}
		pages.forEach((key, status) ->
		{
			if (status == PageStatus.READ)
			{
				expected.putIfAbsent(key, pageNames.getOrDefault(key, key));
			}
			else
			{
				expected.remove(key);
			}
		});
		expectedCache = Collections.unmodifiableMap(expected);
		return expectedCache;
	}

	int clogRead()
	{
		return (int) pages.values().stream().filter(status -> status == PageStatus.READ).count();
	}

	int clogExpected()
	{
		return expected().size();
	}

	/**
	 * The next collection log page to open, or null when all have been.
	 */
	String nextClogPage()
	{
		for (Map.Entry<String, String> page : expected().entrySet())
		{
			if (!pages.containsKey(page.getKey()))
			{
				return page.getValue();
			}
		}
		return null;
	}

	boolean isComplete()
	{
		return nextClogPage() == null && nextArchiveTab() == null
			&& boardsRead.containsAll(EnumSet.of(Board.HOUSE_COUNTERS, Board.DOOM_SCOREBOARD));
	}

	/**
	 * Lowercase, and without a leading "The ", so the collection log's and the kill count's names match.
	 */
	static String normalise(String name)
	{
		String lower = name.trim().toLowerCase(Locale.ROOT);
		return lower.startsWith("the ") ? lower.substring(4) : lower;
	}

	/**
	 * The first time in a text in seconds, e.g. 83.4 for "Personal Best: 1:23.40", or null if it has none (e.g. "-").
	 */
	static Double seconds(String text)
	{
		Matcher matcher = TIME.matcher(text);
		return matcher.find() ? PostiePetePlugin.parseDuration(matcher.group()) : null;
	}

	/**
	 * The progress as saved in the player's RuneLite profile.
	 */
	static class Saved
	{
		Map<String, PageStatus> pages;
		Map<String, String> pageNames;
		List<Board> boards;
		List<String> archiveTabs;
	}

	Saved save()
	{
		Saved saved = new Saved();
		saved.pages = new LinkedHashMap<>(pages);
		saved.pageNames = new LinkedHashMap<>(pageNames);
		saved.boards = new ArrayList<>(boardsRead);
		saved.archiveTabs = new ArrayList<>(archiveTabs.values());
		return saved;
	}

	void load(Saved saved)
	{
		reset();
		if (saved == null)
		{
			return;
		}
		if (saved.pages != null)
		{
			saved.pages.forEach((key, status) ->
			{
				if (key != null && status != null)
				{
					pages.put(key, status);
				}
			});
		}
		if (saved.pageNames != null)
		{
			pageNames.putAll(saved.pageNames);
		}
		if (saved.boards != null)
		{
			saved.boards.stream().filter(board -> board != null).forEach(boardsRead::add);
		}
		if (saved.archiveTabs != null)
		{
			saved.archiveTabs.stream().filter(tab -> tab != null).forEach(this::onArchiveTabRead);
		}
	}
}
