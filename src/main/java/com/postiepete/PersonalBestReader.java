package com.postiepete;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.ScriptID;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.util.Text;

/**
 * Reads the personal best times the player's interfaces show while personal bests are being synced: collection log
 * boss pages, the adventure log's counters in a player-owned house, the Doom of Mokhaiotl scoreboard and the
 * Fractured Archive's board. Only reads what the player opens. Client thread only.
 */
@Slf4j
class PersonalBestReader
{
	/**
	 * A collection log page's personal best is sent by the server when the page is opened, so it can come after the
	 * page is drawn. A page still without a time after this many ticks shows none.
	 */
	private static final int CLOG_TIME_WAIT_TICKS = 3;

	private static final Pattern ADVENTURE_LOG_OWNER = Pattern.compile("The Exploits of (.+)");

	// A counter's personal best, e.g. "Fastest kill: 0:58.20", "Fastest run - (Team size: 4 players): 17:30.00" or
	// "Fastest Room time - (Team size: 4 players): 14:12.00"
	private static final Pattern ADVENTURE_LOG_TIME = Pattern.compile(
		"Fastest (?<kind>[A-Za-z ]+?)(?: - \\(Team size: \\(?(?<scale>[^)]+)\\)\\)?)?: (?<time>[0-9:.]+)");

	private static final String DOOM = "Doom of Mokhaiotl";

	// The Doom of Mokhaiotl scoreboard's personal best per level
	private static final Map<String, Integer> DOOM_PERSONAL_TIMES = new LinkedHashMap<>();

	static
	{
		DOOM_PERSONAL_TIMES.put("Level 1", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_1_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 2", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_2_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 3", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_3_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 4", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_4_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 5", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_5_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 6", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_6_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 7", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_7_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 8", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_8_TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Level 8+", InterfaceID.DomScoreboard.P_TOTAL_LEVEL_8__TIME_VAL);
		DOOM_PERSONAL_TIMES.put("Levels 1-8", InterfaceID.DomScoreboard.P_TIME_FULL_VAL);
	}

	/**
	 * The personal bests one interface showed: a collection log page or Fractured Archive tab (page), or a whole board.
	 */
	@Value
	static class Reading
	{
		PersonalBestSync.Board board;
		String page;
		List<PersonalBestSync.Time> times;
	}

	private final Client client;
	private final PostiePeteConfig config;

	private Consumer<Reading> onRead;
	private Consumer<List<String>> onClogEntries;

	// The collection log boss page waiting for its time, and when it was drawn
	private String clogPage;
	private int clogPageTick;
	private String lastClogSent;

	private boolean adventureLogMenuLoaded;
	private boolean journalLoaded;
	private String adventureLogOwner;

	private boolean doomOpen;
	private String doomLastRead;
	private String doomLastSent;

	private boolean archiveOpen;
	private String archiveLastRead;
	private String archiveLastSent;

	@Inject
	PersonalBestReader(Client client, PostiePeteConfig config)
	{
		this.client = client;
		this.config = config;
	}

	/**
	 * Called with each interface read.
	 */
	void setOnRead(Consumer<Reading> onRead)
	{
		this.onRead = onRead;
	}

	/**
	 * Called with the collection log's boss pages, colour tags removed, whenever the log draws a page.
	 */
	void setOnClogEntries(Consumer<List<String>> onClogEntries)
	{
		this.onClogEntries = onClogEntries;
	}

	void reset()
	{
		clogPage = null;
		lastClogSent = null;
		adventureLogMenuLoaded = false;
		journalLoaded = false;
		adventureLogOwner = null;
		doomOpen = false;
		doomLastRead = null;
		doomLastSent = null;
		archiveOpen = false;
		archiveLastRead = null;
		archiveLastSent = null;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN || event.getGameState() == GameState.HOPPING)
		{
			reset();
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		switch (event.getGroupId())
		{
			case InterfaceID.MENU:
			case InterfaceID.MENU_NEW:
				adventureLogMenuLoaded = true;
				break;
			case InterfaceID.JOURNALSCROLL:
				journalLoaded = true;
				break;
			case InterfaceID.DOM_SCOREBOARD:
				doomOpen = true;
				doomLastRead = null;
				doomLastSent = null;
				break;
			case InterfaceID.TFA_STATS:
				archiveOpen = true;
				archiveLastRead = null;
				archiveLastSent = null;
				break;
			default:
				break;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		if (event.getGroupId() == InterfaceID.DOM_SCOREBOARD)
		{
			doomOpen = false;
		}
		else if (event.getGroupId() == InterfaceID.TFA_STATS)
		{
			archiveOpen = false;
		}
		else if (event.getGroupId() == InterfaceID.COLLECTION)
		{
			clogPage = null;
			lastClogSent = null;
		}
	}

	/**
	 * The collection log draws a page: if it's a boss page, its time is read once it has come.
	 */
	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() != ScriptID.COLLECTION_DRAW_LIST || !config.syncPersonalBests())
		{
			return;
		}

		List<String> bossPages = widgetTexts(client.getWidget(InterfaceID.Collection.BOSS_TEXT));
		if (!bossPages.isEmpty() && onClogEntries != null)
		{
			onClogEntries.accept(bossPages);
		}

		String title = clogHeaderTitle();
		// Only boss pages: the ones in the boss list, or the expected ones if the list can't be read
		boolean bossPage = title != null && (bossPages.isEmpty()
			? PersonalBestSync.COLLECTION_LOG_BOSSES.stream().anyMatch(boss -> PersonalBestSync.normalise(boss).equals(PersonalBestSync.normalise(title)))
			: bossPages.contains(title));
		// Opened from an adventure log in a house: it may be someone else's collection log
		if (!bossPage || client.getVarbitValue(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN) != 0)
		{
			clogPage = null;
			return;
		}
		clogPage = title;
		clogPageTick = client.getTickCount();
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (!config.syncPersonalBests() || client.getLocalPlayer() == null)
		{
			adventureLogMenuLoaded = false;
			journalLoaded = false;
			return;
		}

		readClogPage();
		readAdventureLog();
		if (doomOpen)
		{
			readDoomScoreboard();
		}
		if (archiveOpen)
		{
			readArchiveBoard();
		}
	}

	private void readClogPage()
	{
		if (clogPage == null)
		{
			return;
		}
		// Another page was drawn in the meantime
		if (!clogPage.equals(clogHeaderTitle()))
		{
			clogPage = null;
			return;
		}

		Double best = clogPersonalBest();
		if (best == null && client.getTickCount() - clogPageTick < CLOG_TIME_WAIT_TICKS)
		{
			return;
		}

		String page = clogPage;
		clogPage = null;
		// A page drawn again with nothing new (e.g. the search being toggled) isn't sent again
		String sent = page + "|" + best;
		if (sent.equals(lastClogSent))
		{
			return;
		}
		lastClogSent = sent;
		emit(new Reading(PersonalBestSync.Board.COLLECTION_LOG, page,
			best != null ? List.of(new PersonalBestSync.Time(page, null, best)) : List.of()));
	}

	/**
	 * The page header's "Personal Best: 0:46.80" line in seconds (seen in game), or null if it has none.
	 */
	private Double clogPersonalBest()
	{
		for (String line : widgetTexts(client.getWidget(InterfaceID.Collection.HEADER_TEXT)))
		{
			if (line.toLowerCase(Locale.ROOT).startsWith("personal best"))
			{
				return PersonalBestSync.seconds(line);
			}
		}
		return null;
	}

	private String clogHeaderTitle()
	{
		Widget header = client.getWidget(InterfaceID.Collection.HEADER_TEXT);
		Widget[] children = header != null ? header.getChildren() : null;
		if (children == null || children.length == 0 || children[0] == null)
		{
			return null;
		}
		return clean(children[0].getText());
	}

	/**
	 * The adventure log's counters, a journal scroll with each boss followed by its "Fastest kill: 1:23.40" lines. The
	 * same scroll shows quest journals, so it only counts when it has a personal best. Like RuneLite's chat commands
	 * plugin, it's only read when the adventure log opened before it was the player's own.
	 */
	private void readAdventureLog()
	{
		if (adventureLogMenuLoaded)
		{
			adventureLogMenuLoaded = false;
			adventureLogOwner = readAdventureLogOwner();
		}
		if (!journalLoaded)
		{
			return;
		}
		journalLoaded = false;

		Player localPlayer = client.getLocalPlayer();
		if (adventureLogOwner == null || localPlayer.getName() == null
			|| !Text.toJagexName(adventureLogOwner).equalsIgnoreCase(Text.toJagexName(localPlayer.getName())))
		{
			return;
		}

		Widget textLayer = client.getWidget(InterfaceID.Journalscroll.TEXTLAYER);
		Widget[] children = textLayer != null ? textLayer.getStaticChildren() : null;
		if (children == null)
		{
			return;
		}
		List<String> lines = new ArrayList<>();
		for (Widget child : children)
		{
			lines.add(clean(child.getText()));
		}
		List<PersonalBestSync.Time> times = adventureLogTimes(lines);
		if (!times.isEmpty())
		{
			emit(new Reading(PersonalBestSync.Board.HOUSE_COUNTERS, null, times));
		}
	}

	/**
	 * The personal bests in the counters: each boss's name is on its own line, followed by its counters until an
	 * empty line. The scale is the team size, if the line has one, and says when it's a room time.
	 */
	static List<PersonalBestSync.Time> adventureLogTimes(List<String> lines)
	{
		List<PersonalBestSync.Time> times = new ArrayList<>();
		String boss = null;
		for (String line : lines)
		{
			Matcher matcher = ADVENTURE_LOG_TIME.matcher(line);
			if (line.isEmpty())
			{
				boss = null;
			}
			else if (boss == null)
			{
				boss = line;
			}
			else if (matcher.find())
			{
				String scale = matcher.group("scale");
				String kind = matcher.group("kind");
				if (!kind.equals("kill") && !kind.equals("run"))
				{
					scale = scale != null ? kind + ", " + scale : kind;
				}
				times.add(new PersonalBestSync.Time(boss, scale, PostiePetePlugin.parseDuration(matcher.group("time"))));
			}
		}
		return times;
	}

	private String readAdventureLogOwner()
	{
		String owner = readAdventureLogOwner(InterfaceID.MenuNew.TITLE);
		return owner != null ? owner : readAdventureLogOwner(InterfaceID.Menu.LJ_LAYER2);
	}

	private String readAdventureLogOwner(int componentId)
	{
		Widget title = client.getWidget(componentId);
		if (title == null)
		{
			return null;
		}
		String owner = matchAdventureLogOwner(title.getText());
		if (owner != null || title.getChildren() == null)
		{
			return owner;
		}
		for (Widget child : title.getChildren())
		{
			owner = child == null ? null : matchAdventureLogOwner(child.getText());
			if (owner != null)
			{
				return owner;
			}
		}
		return null;
	}

	private static String matchAdventureLogOwner(String text)
	{
		if (text == null)
		{
			return null;
		}
		Matcher matcher = ADVENTURE_LOG_OWNER.matcher(Text.removeTags(text));
		return matcher.find() ? matcher.group(1) : null;
	}

	/**
	 * The scoreboard's personal best per level, sent once they have stopped changing (the board can fill in over a
	 * tick or two) and again whenever they change, e.g. when the player switches between its views.
	 */
	private void readDoomScoreboard()
	{
		List<PersonalBestSync.Time> times = new ArrayList<>();
		DOOM_PERSONAL_TIMES.forEach((level, componentId) ->
		{
			Widget widget = client.getWidget(componentId);
			Double seconds = widget != null && widget.getText() != null ? PersonalBestSync.seconds(widget.getText()) : null;
			if (seconds != null)
			{
				times.add(new PersonalBestSync.Time(DOOM, level, seconds));
			}
		});

		String read = times.toString();
		boolean settled = read.equals(doomLastRead);
		doomLastRead = read;
		if (!settled || times.isEmpty() || read.equals(doomLastSent))
		{
			return;
		}
		doomLastSent = read;
		emit(new Reading(PersonalBestSync.Board.DOOM_SCOREBOARD, null, times));
	}

	/**
	 * The Fractured Archive's board shows one tab at a time, each a table the game fills in: the whole raid
	 * ("Overall") or a boss, with a Personal column. Each tab is sent once its table has stopped changing.
	 */
	private void readArchiveBoard()
	{
		Widget spinner = client.getWidget(InterfaceID.TfaStats.ALL_STATS_LOADING_SPINNER);
		if (spinner != null && !spinner.isHidden())
		{
			return;
		}

		List<String> cells = new ArrayList<>();
		collectTexts(client.getWidget(InterfaceID.TfaStats.UNIVERSE), cells);
		String read = cells.toString();
		boolean settled = read.equals(archiveLastRead);
		archiveLastRead = read;
		ArchiveTab tab = archiveTab(cells);
		if (!settled || tab == null || read.equals(archiveLastSent))
		{
			return;
		}
		archiveLastSent = read;
		emit(new Reading(PersonalBestSync.Board.FRACTURED_ARCHIVE, tab.name, tab.times));
	}

	@Value
	static class ArchiveTab
	{
		String name;
		List<PersonalBestSync.Time> times;
	}

	// "2 Player", a team size's row under "Completion Time"
	private static final Pattern ARCHIVE_SCALE_ROW = Pattern.compile("\\d+ Players?");

	// Personal, Global, Global Today and World Today
	private static final int ARCHIVE_COLUMNS = 4;

	/**
	 * A Fractured Archive tab's name and personal bests, e.g. "Bork" with "2 Player" 1:45.00, or null if the cells
	 * aren't a whole tab. The game creates the cells as the tab's name, its columns ("Personal" first), every row's
	 * label, then every row's cells in turn. The team sizes' rows come last, a cell per column each ("-" for none).
	 */
	static ArchiveTab archiveTab(List<String> cells)
	{
		int personal = cells.indexOf("Personal");
		if (personal < 1)
		{
			return null;
		}
		List<String> scales = new ArrayList<>();
		List<String> values = new ArrayList<>();
		for (String cell : cells.subList(personal + 1, cells.size()))
		{
			if (ARCHIVE_SCALE_ROW.matcher(cell).matches())
			{
				scales.add(cell);
			}
			else if (cell.equals("-") || PersonalBestSync.seconds(cell) != null)
			{
				values.add(cell);
			}
		}
		int first = values.size() - scales.size() * ARCHIVE_COLUMNS;
		if (scales.isEmpty() || first < 0)
		{
			return null;
		}

		String name = cells.get(personal - 1);
		List<PersonalBestSync.Time> times = new ArrayList<>();
		for (int i = 0; i < scales.size(); i++)
		{
			Double seconds = PersonalBestSync.seconds(values.get(first + i * ARCHIVE_COLUMNS));
			if (seconds != null)
			{
				times.add(new PersonalBestSync.Time(name, scales.get(i), seconds));
			}
		}
		return new ArchiveTab(name, times);
	}

	private void emit(Reading reading)
	{
		log.debug("Personal best sync read {} {}: {} times", reading.getBoard(), reading.getPage(), reading.getTimes().size());
		if (onRead != null)
		{
			onRead.accept(reading);
		}
	}

	/**
	 * The texts of a widget's dynamic children, tags removed, empty ones left out.
	 */
	private static List<String> widgetTexts(Widget parent)
	{
		Widget[] children = parent != null ? parent.getChildren() : null;
		if (children == null)
		{
			return Collections.emptyList();
		}
		List<String> texts = new ArrayList<>();
		for (Widget child : children)
		{
			String text = child != null ? clean(child.getText()) : "";
			if (!text.isEmpty())
			{
				texts.add(text);
			}
		}
		return texts;
	}

	/**
	 * The texts of a widget and everything in it, in the order the game created them, tags removed, empty ones left
	 * out.
	 */
	private static void collectTexts(Widget widget, List<String> texts)
	{
		if (widget == null || widget.isHidden())
		{
			return;
		}
		String text = widget.getType() == WidgetType.TEXT ? clean(widget.getText()) : "";
		if (!text.isEmpty())
		{
			texts.add(text);
		}
		for (Widget[] children : new Widget[][]{widget.getStaticChildren(), widget.getDynamicChildren(),
			widget.getNestedChildren()})
		{
			if (children != null)
			{
				for (Widget child : children)
				{
					collectTexts(child, texts);
				}
			}
		}
	}

	private static String clean(String text)
	{
		return text == null ? "" : Text.removeTags(text.replace("<br>", " ")).replace(' ', ' ').trim();
	}
}
