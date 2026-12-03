package com.postiepete;

import java.util.List;

/**
 * The personal best times one interface showed, read while syncing personal bests: a collection log boss page, the
 * adventure log's counters, the Doom of Mokhaiotl scoreboard or the Fractured Archive's board.
 */
class PersonalBestBackfillEvent extends PostieEvent
{
	/**
	 * Which interface: "collection_log", "adventure_log_counters", "doom_scoreboard" or "fractured_archive_board".
	 */
	final String board;

	/**
	 * The collection log page, e.g. "Zulrah", or the Fractured Archive board's tab, e.g. "Overall" or "Bork". Null for
	 * the other boards.
	 */
	final String page;

	/**
	 * The personal bests the interface showed, each as the boss or activity, the team size or level (null when there's
	 * only one) and the time in seconds. Empty when it showed none.
	 */
	final List<PersonalBestSync.Time> times;

	PersonalBestBackfillEvent(Common common, PersonalBestSync.Board board, String page, List<PersonalBestSync.Time> times)
	{
		super(PERSONAL_BEST_BACKFILL, common);
		this.board = board.key;
		this.page = page;
		this.times = times;
	}
}
