package com.postiepete;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.Text;

/**
 * While personal bests are being synced: marks the collection log's boss pages that still have to be opened.
 */
class CollectionLogSyncOverlay extends Overlay
{
	private static final Color PENDING_FILL = new Color(255, 152, 31, 60);
	private static final Color PENDING_BORDER = new Color(255, 152, 31, 200);

	private final Client client;
	private final PostiePeteConfig config;
	private final PersonalBestSync sync;

	@Inject
	CollectionLogSyncOverlay(PostiePetePlugin plugin, Client client, PostiePeteConfig config)
	{
		this.client = client;
		this.config = config;
		this.sync = plugin.getPersonalBestSync();
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.COLLECTION);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.syncPersonalBests())
		{
			return null;
		}
		Widget container = client.getWidget(InterfaceID.Collection.BOSS_CONTAINER);
		Widget list = client.getWidget(InterfaceID.Collection.BOSS_TEXT);
		Widget[] entries = list != null ? list.getChildren() : null;
		if (container == null || container.isHidden() || entries == null)
		{
			return null;
		}

		// The list scrolls: only draw inside its visible area
		Shape clip = graphics.getClip();
		graphics.setClip(container.getBounds());
		for (Widget entry : entries)
		{
			if (entry == null || entry.isHidden() || entry.getText() == null || entry.getText().isEmpty())
			{
				continue;
			}
			if (!sync.isPending(Text.removeTags(entry.getText())))
			{
				continue;
			}
			Rectangle bounds = entry.getBounds();
			graphics.setColor(PENDING_FILL);
			graphics.fill(bounds);
			graphics.setColor(PENDING_BORDER);
			graphics.draw(new Rectangle(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1));
		}
		graphics.setClip(clip);
		return null;
	}
}
