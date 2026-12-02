package com.postiepete;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import com.google.gson.Gson;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import net.runelite.api.Client;
import net.runelite.client.ui.overlay.OverlayPosition;
import org.junit.Test;

public class ToastOverlayTest
{
	private static final int LINE = 0xff3a3a3a;

	private final ToastOverlay overlay = new ToastOverlay(null, (id, quantity) -> null,
		PostiePeteConfig.ToastStyle.B1_TOAST);

	@Test
	public void theToastStartsTopRightAndTheMedallionTopCentre()
	{
		assertEquals(OverlayPosition.TOP_RIGHT, overlay.getPosition());
		assertEquals(OverlayPosition.TOP_CENTER, new ToastOverlay(null, (id, quantity) -> null,
			PostiePeteConfig.ToastStyle.P2_MEDALLION).getPosition());
	}

	private ToastOverlay.Layout layout(String json)
	{
		return overlay.layout(EventPopup.fromPaste(new Gson(), json.replace('`', '"')).popups.get(0));
	}

	@Test
	public void aFullToastKeepsItsLayout()
	{
		ToastOverlay.Layout l = layout("{`title`: {`text`: `T`}, `main`: `M`, `detail`: `D`, `icon`: {`itemId`: 1},"
			+ " `progress`: {`type`: `bar`, `to`: 1, `of`: 2}}");
		assertEquals(68, l.x);
		assertEquals(23, l.titleY);
		assertEquals(38, l.mainY);
		assertEquals(51, l.detailY);
		assertEquals(57, l.rowY);
		assertEquals(76, l.height);
	}

	@Test
	public void withoutAnItemTheTextStartsAtTheEdge()
	{
		ToastOverlay.Layout l = layout("{`title`: {`text`: `T`}, `main`: `M`}");
		assertEquals(12, l.x);
		assertEquals(23, l.titleY);
		assertEquals(38, l.mainY);
		assertEquals(-1, l.detailY);
		assertEquals(49, l.height);
	}

	@Test
	public void missingLinesCloseUp()
	{
		ToastOverlay.Layout l = layout("{`main`: `M`, `progress`: {`type`: `bar`, `to`: 1, `of`: 2}}");
		assertEquals(-1, l.titleY);
		assertEquals(23, l.mainY);
		assertEquals(29, l.rowY);
		assertEquals(48, l.height);
	}

	@Test
	public void shortTextIsCentredBesideTheItem()
	{
		ToastOverlay.Layout l = layout("{`title`: {`text`: `T`}, `main`: `M`, `icon`: {`itemId`: 1}}");
		assertEquals(76, l.height);
		// Text block 23..49 in a 76 px card: moved down 13 px
		assertEquals(36, l.titleY);
		assertEquals(51, l.mainY);
	}

	@Test
	public void theCompleteLineTakesTheDetailsPlace()
	{
		overlay.celebration = PostiePeteConfig.Celebration.FULL;
		ToastOverlay.Layout l = layout("{`title`: {`text`: `T`}, `main`: `M`, `complete`: {`line`: `Done`}}");
		assertEquals(51, l.detailY);

		overlay.celebration = PostiePeteConfig.Celebration.OFF;
		l = layout("{`title`: {`text`: `T`}, `main`: `M`, `complete`: {`line`: `Done`}}");
		assertEquals(-1, l.detailY);
	}

	@Test
	public void trimsAPackEdgeDownToItsLine()
	{
		// OSRS Dark 2010's top edge: 32x32, see-through apart from a 3 px line 13 px down
		BufferedImage edge = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
		for (int y = 13; y < 16; y++)
		{
			for (int x = 0; x < 32; x++)
			{
				edge.setRGB(x, y, LINE);
			}
		}

		BufferedImage trimmed = ToastOverlay.trimmed(edge);
		assertEquals(32, trimmed.getWidth());
		assertEquals(3, trimmed.getHeight());
		assertEquals(LINE, trimmed.getRGB(0, 0));
		assertEquals(LINE, trimmed.getRGB(31, 2));
	}

	@Test
	public void keepsAPieceWithoutPadding()
	{
		BufferedImage edge = new BufferedImage(3, 16, BufferedImage.TYPE_INT_ARGB);
		edge.setRGB(0, 0, LINE);
		edge.setRGB(2, 15, LINE);
		assertSame(edge, ToastOverlay.trimmed(edge));
	}

	@Test
	public void keepsAnEmptyPiece()
	{
		BufferedImage empty = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
		assertSame(empty, ToastOverlay.trimmed(empty));
	}

	@Test
	public void showsHowManyAreStillNeeded()
	{
		EventPopup e = set(new boolean[]{true, true, false, false, false}, 3);
		assertEquals("1 to go", ToastOverlay.delta(e));
		e.litAfter = new boolean[]{true, true, true, false, false};
		assertEquals("Complete!", ToastOverlay.delta(e));
	}

	@Test
	public void keepsTheWholeSetWhenItFits()
	{
		EventPopup e = set(new boolean[]{false, true, false, false, false}, 3);
		assertArrayEquals(new int[]{0, 1, 2, 3, 4}, ToastOverlay.iconOrder(e, 200));
	}

	@Test
	public void putsObtainedItemsFirstWhenTheSetIsTooLong()
	{
		// Seven items, room for five boxes: four items and the "+N" box
		EventPopup e = set(new boolean[]{false, false, true, false, true, false, false}, 3);
		assertArrayEquals(new int[]{2, 4, 0, 1}, ToastOverlay.iconOrder(e, 5 * 34 - 4));
	}

	@Test
	public void greysAnImageAndKeepsItsAlpha()
	{
		BufferedImage img = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
		img.setRGB(0, 0, 0x80ff0000);
		int grey = ToastOverlay.greyscale(img).getRGB(0, 0);
		assertEquals(0x80, grey >>> 24);
		assertEquals(77, grey & 0xff);
		assertEquals(77, (grey >> 8) & 0xff);
	}

	@Test
	public void turnsTheFrameLineGoldAndKeepsBlack()
	{
		BufferedImage piece = new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB);
		piece.setRGB(0, 0, 0xff000000);
		piece.setRGB(1, 0, 0xff505050);
		piece.setRGB(2, 0, 0x00000000);
		BufferedImage gold = ToastOverlay.goldTinted(piece);
		assertEquals(0xff000000, gold.getRGB(0, 0));
		assertEquals(0xffffd76a, gold.getRGB(1, 0));
		assertEquals(0, gold.getRGB(2, 0) >>> 24);
	}

	@Test
	public void aBarOfFewStepsGrowsSmoothly()
	{
		// 0 to 1 of 6 on a 120 px bar: the new sixth is 20 px and fills a bit at a time, not all at once halfway
		assertEquals(0, ToastOverlay.fillWidth(0, 1, 6, 0f, 120));
		assertEquals(5, ToastOverlay.fillWidth(0, 1, 6, 0.25f, 120));
		assertEquals(10, ToastOverlay.fillWidth(0, 1, 6, 0.5f, 120));
		assertEquals(20, ToastOverlay.fillWidth(0, 1, 6, 1f, 120));
		// Past the goal the bar is just full
		assertEquals(120, ToastOverlay.fillWidth(5, 9, 6, 1f, 120));
	}

	@Test
	public void theMedallionStaysPutWhateverItsLabelHolds()
	{
		Dimension shortSize = drawMedallion("{`title`: {`text`: `T`}, `progress`: {`type`: `bar`, `to`: 1, `of`: 2}}");
		Dimension longSize = drawMedallion("{`title`: {`text`: `A much longer title than the label has room for`},"
			+ " `main`: `And a long main line as well`, `progress`: {`type`: `bar`, `to`: 1, `of`: 2}}");
		assertEquals(shortSize, longSize);
		assertEquals(ToastOverlay.WIDTH, shortSize.width);
	}

	private static Dimension drawMedallion(String json)
	{
		// A client with no sprites, so the frame and badge take their plain colours
		Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
			(proxy, method, args) -> null);
		ToastOverlay medallion = new ToastOverlay(client, (id, quantity) -> null,
			PostiePeteConfig.ToastStyle.P2_MEDALLION);
		EventPopup e = EventPopup.fromPaste(new Gson(), json.replace('`', '"')).popups.get(0);
		BufferedImage img = new BufferedImage(400, 100, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		Dimension size = medallion.draw(g, e, 2000, 0, 1f);
		g.dispose();
		// The ring, a couple of pixels in from the top of the medallion's centre line
		assertEquals(0xff, img.getRGB(ToastOverlay.MEDALLION_CX, 2) >>> 24);
		return size;
	}

	private static EventPopup set(boolean[] litAfter, int need)
	{
		EventPopup e = new EventPopup();
		e.kind = EventPopup.Kind.ICONS;
		e.icons = new int[litAfter.length];
		e.litBefore = new boolean[litAfter.length];
		e.litAfter = litAfter;
		e.need = need;
		return e;
	}
}
