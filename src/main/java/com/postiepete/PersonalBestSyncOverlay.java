package com.postiepete;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/**
 * While personal bests are being synced: which interfaces still have to be opened.
 */
class PersonalBestSyncOverlay extends OverlayPanel
{
	private static final Color DONE = new Color(0x0dc10d);
	private static final Color TO_DO = new Color(0xff981f);
	private static final int WIDTH = 190;

	private final Client client;
	private final PostiePeteConfig config;
	private final PersonalBestSync sync;

	@Inject
	PersonalBestSyncOverlay(PostiePetePlugin plugin, Client client, PostiePeteConfig config)
	{
		super(plugin);
		this.client = client;
		this.config = config;
		this.sync = plugin.getPersonalBestSync();
		setPosition(OverlayPosition.TOP_LEFT);
		setPriority(PRIORITY_LOW);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.syncPersonalBests() || client.getGameState() != GameState.LOGGED_IN)
		{
			return null;
		}

		panelComponent.setPreferredSize(new Dimension(WIDTH, 0));
		panelComponent.getChildren().add(TitleComponent.builder()
			.text("Personal best sync")
			.color(sync.isComplete() ? DONE : Color.WHITE)
			.build());

		progress("Collection log bosses", sync.clogRead(), sync.clogExpected(), sync.nextClogPage());
		board("House counters", PersonalBestSync.Board.HOUSE_COUNTERS);
		board("Doom scoreboard", PersonalBestSync.Board.DOOM_SCOREBOARD);
		progress("Fractured Archive tabs", sync.archiveRead(), sync.archiveExpected(), sync.nextArchiveTab());
		return super.render(graphics);
	}

	/**
	 * "read/expected", and the next one to open while there is one.
	 */
	private void progress(String name, int read, int expected, String next)
	{
		panelComponent.getChildren().add(LineComponent.builder()
			.left(name)
			.right(read + "/" + expected)
			.rightColor(next == null ? DONE : TO_DO)
			.build());
		if (next != null)
		{
			panelComponent.getChildren().add(LineComponent.builder()
				.left("  Open next:")
				.right(next)
				.rightColor(TO_DO)
				.build());
		}
	}

	private void board(String name, PersonalBestSync.Board board)
	{
		boolean read = sync.isRead(board);
		panelComponent.getChildren().add(LineComponent.builder()
			.left(name)
			.right(read ? "Read" : "Open it")
			.rightColor(read ? DONE : TO_DO)
			.build());
	}
}
