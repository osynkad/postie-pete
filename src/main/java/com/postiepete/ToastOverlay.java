package com.postiepete;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.TexturePaint;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;
import net.runelite.api.Client;
import net.runelite.api.SpritePixels;
import net.runelite.api.gameval.SpriteID;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Event popups, in one of two styles (B1 toast, P2 medallion), drawn as a RuneLite overlay so they
 * animate smoothly and can be moved with Alt + drag. Only the parts a popup has are drawn. The frame is painted with the
 * game's own sprites, taking a resource pack's replacement sprite when one is loaded, so packs still re-skin it.
 * Rendered, and only to be called, on the client thread.
 */
class ToastOverlay extends Overlay
{
	interface ItemImages
	{
		BufferedImage get(int itemId, int quantity);
	}

	static final int WIDTH = 280;
	// With an item slot: the slot and the space around it
	private static final int MIN_HEIGHT = 76;
	private static final int SLOT_TEXT_X = 68;
	private static final int TEXT_X = 12;
	private static final int RIGHT = WIDTH - 10;
	// Popups waiting behind the one that's up; the oldest goes when there are more
	static final int MAX_QUEUE = 5;

	// Timeline, in milliseconds from the toast appearing
	private static final long IN_MS = 280;
	private static final long ICON_FROM = 120;
	private static final long ICON_MS = 320;
	private static final long FILL_FROM = 520;
	private static final long FILL_MS = 520;
	private static final long SHINE_MS = 520;
	private static final long DELTA_FROM = 420;
	private static final long DELTA_MS = 360;
	static final long HOLD_UNTIL = 5600;
	private static final long OUT_MS = 380;

	private static final Color WHITE = Color.WHITE;
	private static final Color SHADOW = Color.BLACK;
	private static final Color BAR_BACK = new Color(0x15130f);
	private static final Color BAR_EDGE = Color.BLACK;
	private static final Color FILL_TOP = new Color(0xf7c64a);
	private static final Color FILL_BOTTOM = new Color(0xc9861c);
	private static final Color NEW_TOP = new Color(0xfff1b8);
	private static final Color NEW_BOTTOM = new Color(0xf0b43a);
	private static final Color RED_TOP = new Color(0xd8604a);
	private static final Color RED_BOTTOM = new Color(0x8e2a1c);
	private static final Color RED = new Color(0xff3a2a);
	private static final Color DONE_TOP = new Color(0x86e86e);
	private static final Color DONE_BOTTOM = new Color(0x1f9a2a);
	private static final Color OUTLINE = new Color(0xffd76a);
	private static final Color MORE_TEXT = new Color(0xc8c8c8);
	private static final Color BOX_WARM = new Color(0x6b4a14);

	// Celebration timeline. Full: the last part fills slowly, everything freezes for a moment, then the burst.
	private static final long SLOW_FILL_MS = 1000;
	private static final long HITSTOP_MS = 90;
	private static final long FOIL_FROM = 150;
	private static final long FOIL_MS = 600;
	private static final long RANK_FROM = 450;
	private static final long RANK_MS = 300;

	// Counts, with up to two decimals for fractional ones such as a drop goal's expected drops
	private static final NumberFormat NUMBERS = NumberFormat.getNumberInstance(Locale.ENGLISH);

	static
	{
		NUMBERS.setMaximumFractionDigits(2);
	}

	private final Client client;
	private final ItemImages itemImages;

	// Sprite images, made once, and again when a resource pack swaps the sprite. The source is the pack's
	// replacement, or null for the game's own sprite.
	private final Map<Integer, SpritePixels> spriteSource = new HashMap<>();
	private final Map<Integer, BufferedImage> spriteImage = new HashMap<>();
	private final Map<Integer, BufferedImage> greyImages = new HashMap<>();
	// Celebration outlines, by item image
	private final Map<BufferedImage, BufferedImage> outlines = new java.util.WeakHashMap<>();
	// Gold copies of border pieces, dropped with the piece when a resource pack swaps it
	private final Map<BufferedImage, BufferedImage> goldPieces = new java.util.WeakHashMap<>();

	private final List<EventPopup> queue = new ArrayList<>();
	private EventPopup current;
	boolean plainFrame;
	PostiePeteConfig.ToastStyle style;
	PostiePeteConfig.Celebration celebration = PostiePeteConfig.Celebration.FULL;
	// P2's label, eased towards where it should be each frame so hovering slides it back out smoothly
	private float labelOpen;
	private long shownAt = -1;
	// Time spent hovered, which doesn't count towards the toast going away
	private long pausedMs;
	private long lastFrame;

	/**
	 * One overlay per style, so RuneLite keeps a separate Alt + drag position for each.
	 */
	ToastOverlay(Client client, ItemManager itemManager, PostiePeteConfig.ToastStyle style)
	{
		this(client, (id, quantity) -> quantity > 1 ? itemManager.getImage(id, quantity, true)
			: itemManager.getImage(id), style);
	}

	ToastOverlay(Client client, ItemImages itemImages, PostiePeteConfig.ToastStyle style)
	{
		this.client = client;
		this.itemImages = itemImages;
		this.style = style;
		// B1 starts in the top right corner, under the XP tracker, which has a higher priority so it stays on top;
		// the medallion starts at the top centre
		setPosition(style == PostiePeteConfig.ToastStyle.B1_TOAST ? OverlayPosition.TOP_RIGHT
			: OverlayPosition.TOP_CENTER);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setMovable(true);
		setSnappable(true);
	}

	/**
	 * RuneLite saves an overlay's position under its name. B1 keeps the name it had, so its position carries over.
	 */
	@Override
	public String getName()
	{
		switch (style)
		{
			case P2_MEDALLION:
				return "Postie Pete medallion";
			default:
				return "Postie Pete event toast";
		}
	}

	/**
	 * Shows these now, one after another, in place of whatever is up or waiting.
	 */
	void show(Collection<EventPopup> popups)
	{
		queue.clear();
		start(null);
		enqueue(popups);
	}

	/**
	 * Queues popups behind the one that's up. A popup with the same key as one already up or waiting takes its place,
	 * so a quick run of kills on the same goal shows as one popup that updates.
	 */
	void enqueue(Collection<EventPopup> popups)
	{
		for (EventPopup popup : popups)
		{
			if (popup.key != null && current != null && popup.key.equals(current.key))
			{
				// Already in: the new content replaces it without sliding in again
				float open = labelOpen;
				start(popup);
				shownAt -= IN_MS;
				labelOpen = open;
				continue;
			}
			int same = indexOfKey(popup.key);
			if (same >= 0)
			{
				queue.set(same, popup);
				continue;
			}
			queue.add(popup);
			while (queue.size() > MAX_QUEUE)
			{
				queue.remove(0);
			}
		}
		if (current == null && !queue.isEmpty())
		{
			start(queue.remove(0));
		}
	}

	private int indexOfKey(String key)
	{
		if (key == null)
		{
			return -1;
		}
		for (int i = 0; i < queue.size(); i++)
		{
			if (key.equals(queue.get(i).key))
			{
				return i;
			}
		}
		return -1;
	}

	private void start(EventPopup popup)
	{
		current = popup;
		labelOpen = 0f;
		shownAt = popup == null ? -1 : System.currentTimeMillis();
		pausedMs = 0;
		lastFrame = shownAt;
		// A timer sent without a start drains from full, starting now
		if (popup != null && popup.kind == EventPopup.Kind.TIMER && popup.startedAt == 0)
		{
			popup.startedAt = Math.min(shownAt, popup.endsAt - 1);
		}
	}

	void hide()
	{
		queue.clear();
		start(null);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (shownAt < 0 || current == null)
		{
			return null;
		}
		long now = System.currentTimeMillis();
		long t = now - shownAt - pausedMs;
		boolean holding = isHovered();
		// Hold still while hovered, once fully in
		if (holding && t > HOLD_UNTIL - 1)
		{
			pausedMs += now - lastFrame;
			t = now - shownAt - pausedMs;
		}
		long dt = now - lastFrame;
		lastFrame = now;
		if (t > HOLD_UNTIL + OUT_MS)
		{
			start(queue.isEmpty() ? null : queue.remove(0));
			return null;
		}
		labelOpen += (labelTarget(t, holding) - labelOpen) * clamp(dt / 90f);
		return draw(g, current, t, now, labelOpen);
	}

	/**
	 * Draws a popup as it looks t milliseconds in. nowMs, the time of day in epoch milliseconds, is for live parts such
	 * as a countdown. labelOpen is how far P2's label is slid out (0 to 1), or -1 to work it out from t alone.
	 */
	Dimension draw(Graphics2D g, EventPopup e, long t, long nowMs, float labelOpen)
	{
		float in = phase(t, 0, IN_MS);
		float out = t > HOLD_UNTIL ? phase(t, HOLD_UNTIL, OUT_MS) : 0f;
		float alpha = in * (1f - out);
		int slide = Math.round((1f - in) * -14f + out * -8f);

		Composite oldComposite = g.getComposite();
		AffineTransform oldTransform = g.getTransform();
		Shape oldClip = g.getClip();
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
		g.translate(0, slide);

		// The content's own clock, which stands still during the hitstop
		long tc = celebrationTime(e, t);
		Dimension size;
		switch (style)
		{
			case P2_MEDALLION:
				size = drawMedallion(g, e, tc, nowMs, labelOpen >= 0 ? labelOpen : labelTarget(t, false));
				break;
			default:
				size = drawToast(g, e, tc, nowMs);
				break;
		}

		g.setTransform(oldTransform);
		g.setComposite(oldComposite);
		g.setClip(oldClip);
		return size;
	}

	/**
	 * Where B1's parts go. Only the parts the popup has get a place: without an item the text starts at the left edge,
	 * and each missing line or progress row closes up. Baselines are -1 for lines that aren't there.
	 */
	static final class Layout
	{
		int x;
		int titleY = -1;
		int mainY = -1;
		int detailY = -1;
		int rowY;
		int height;
	}

	Layout layout(EventPopup e)
	{
		Layout l = new Layout();
		boolean slot = e.itemId >= 0;
		l.x = slot ? SLOT_TEXT_X : TEXT_X;

		// Baselines from the top: the title, then the main line 15 px under it, then the detail 13 px under that
		int y = 23;
		int last = y;
		if (!e.title.isEmpty())
		{
			l.titleY = last = y;
			y += 15;
		}
		if (!e.main.isEmpty())
		{
			l.mainY = last = y;
			y += 13;
		}
		if (!e.detail.isEmpty() || showRank(e))
		{
			l.detailY = last = y;
		}

		l.rowY = last + 6;
		int bottom;
		switch (e.kind)
		{
			case NONE:
				bottom = last + 11;
				break;
			case ICONS:
				bottom = l.rowY - 1 + ICON_BOX + 12;
				break;
			case RANK:
				bottom = l.rowY + 9 + 10;
				break;
			default:
				bottom = l.rowY + ROW_H + 12;
				break;
		}

		// Next to an item slot, a short popup keeps the slot's height and its text is centred beside it
		l.height = Math.max(bottom, slot ? MIN_HEIGHT : 0);
		int shift = (l.height - bottom) / 2;
		if (shift > 0)
		{
			l.titleY = l.titleY < 0 ? -1 : l.titleY + shift;
			l.mainY = l.mainY < 0 ? -1 : l.mainY + shift;
			l.detailY = l.detailY < 0 ? -1 : l.detailY + shift;
			l.rowY += shift;
		}
		return l;
	}

	private Dimension drawToast(Graphics2D g, EventPopup e, long t, long nowMs)
	{
		Layout l = layout(e);
		drawFrame(g, 0, 0, WIDTH, l.height, true);
		if (e.itemId >= 0)
		{
			drawSlot(g, e, t, (l.height - SLOT) / 2);
		}
		drawText(g, e, t, l);

		float fill = fillProgress(e, t);
		switch (e.kind)
		{
			case SEGMENTS:
				drawSegments(g, e, t, fill, l);
				break;
			case BAR:
				drawBar(g, e, t, fill, l);
				break;
			case ICONS:
				drawIcons(g, e, t, l);
				break;
			case RANK:
				drawRank(g, e, t, l);
				break;
			case TIMER:
				drawTimer(g, e, nowMs, l);
				break;
			default:
				break;
		}
		drawFoil(g, e, t, new Rectangle(0, 0, WIDTH, l.height));
		return new Dimension(WIDTH, l.height);
	}

	/**
	 * The detail, with a rank's new place or a timer's time left after it, since the medallion's label has no progress
	 * row to show those in.
	 */
	private static String labelGoal(EventPopup e, long nowMs)
	{
		String extra;
		switch (e.kind)
		{
			case RANK:
				extra = "now " + e.rankTo;
				break;
			case TIMER:
				extra = timeLeft(e, nowMs) + " left";
				break;
			default:
				return e.detail;
		}
		return e.detail.isEmpty() ? extra : e.detail + " - " + extra;
	}

	// ---------------------------------------------------------------- P2 medallion

	private static final int DISC_R = 25;
	private static final int RING_W = 5;
	private static final long LABEL_FROM = 520;
	private static final long LABEL_MS = 300;
	private static final long LABEL_HIDE = 4300;
	private static final int MED_OUTER = DISC_R + RING_W + 1;
	private static final int MED_SIZE = MED_OUTER * 2;
	// Room kept for the label left of the medallion, so the overlay is as wide as B1's and its size never changes
	private static final int LABEL_ROOM = WIDTH - 6 - MED_SIZE;
	// The medallion's centre within the overlay. It stays put whatever the label holds, so a dragged or snapped
	// medallion doesn't jump about between popups; a label wider than its room reaches out past the overlay's left.
	static final int MEDALLION_CX = LABEL_ROOM + 6 + MED_OUTER;
	static final int MEDALLION_CY = MED_OUTER;

	/**
	 * A round item badge with a progress ring. A label slides out to its left with the details, then tucks back in.
	 */
	private Dimension drawMedallion(Graphics2D g, EventPopup e, long t, long nowMs, float labelOpen)
	{
		Font bold = FontManager.getRunescapeBoldFont();
		Font regular = FontManager.getRunescapeFont();
		Font small = FontManager.getRunescapeSmallFont();
		String delta = delta(e);
		String mainLine = e.main.isEmpty() ? delta : e.main + (delta.isEmpty() ? "" : "  " + delta);
		String goal = labelGoal(e, nowMs);
		boolean showGoal = !goal.isEmpty() || showRank(e);
		int labelW = Math.max(Math.max(g.getFontMetrics(bold).stringWidth(e.title), rankWidth(g, e, small)),
			Math.max(g.getFontMetrics(regular).stringWidth(mainLine), g.getFontMetrics(small).stringWidth(goal))) + 22;
		// The label's lines close up around any that aren't there: 14 px under the title, 12 under the main line
		int titleY = -1;
		int mainY = -1;
		int goalY = -1;
		int y = 16;
		int last = y;
		if (!e.title.isEmpty())
		{
			titleY = last = y;
			y += 14;
		}
		if (!mainLine.isEmpty())
		{
			mainY = last = y;
			y += 12;
		}
		if (showGoal)
		{
			goalY = last = y;
		}
		int labelH = last + 6;
		int outer = MED_OUTER;
		int medSize = MED_SIZE;
		int width = LABEL_ROOM + 6 + medSize;
		int height = medSize + 15;
		int cx = MEDALLION_CX;
		int cy = MEDALLION_CY;
		// The label's left edge, right up against the medallion
		int labelX = LABEL_ROOM - labelW;

		// Label, revealed from the medallion side
		if (labelOpen > 0f)
		{
			Shape clip = g.getClip();
			int shown = Math.round(labelW * labelOpen);
			g.clipRect(LABEL_ROOM - shown, 0, shown, height);
			int ly = (medSize - labelH) / 2;
			drawFrame(g, labelX, ly, labelW, labelH, true);
			int right = LABEL_ROOM - 11;
			if (titleY >= 0)
			{
				textRight(g, bold, e.title, right, ly + titleY, e.accent);
			}
			if (mainY >= 0)
			{
				int dw = delta.isEmpty() ? 0 : g.getFontMetrics(regular).stringWidth("  " + delta);
				textRight(g, regular, e.main, right - dw, ly + mainY, e.mainColor);
				if (!delta.isEmpty())
				{
					textRight(g, regular, delta, right, ly + mainY, e.deltaColor);
				}
			}
			if (goalY >= 0)
			{
				drawSwap(g, e, t, small, goal, e.detailColor, right, ly + goalY, true);
			}
			g.setClip(clip);
		}

		// Ring: black edge, dark track, then the filled part clockwise from the top
		g.setColor(Color.BLACK);
		g.fillOval(cx - outer, cy - outer, medSize, medSize);
		int ringR = DISC_R + RING_W;
		g.setColor(BAR_BACK);
		g.fillOval(cx - ringR, cy - ringR, ringR * 2, ringR * 2);
		float[] progress = progress(e, nowMs);
		if (progress != null)
		{
			float fill = fillProgress(e, t);
			float frac = progress[0] + (progress[1] - progress[0]) * fill;
			float m = doneMix(e, t);
			g.setColor(e.kind == EventPopup.Kind.TIMER ? timerColors(timerLeft(e, nowMs))[0] : fillTop(false, m));
			g.fillArc(cx - ringR, cy - ringR, ringR * 2, ringR * 2, 90, -Math.round(360 * frac));
			// The part added this time, brighter
			int fromDeg = Math.round(360 * progress[0]);
			int nowDeg = Math.round(360 * frac);
			if (nowDeg > fromDeg && e.kind != EventPopup.Kind.TIMER)
			{
				g.setColor(fillTop(true, m));
				g.fillArc(cx - ringR, cy - ringR, ringR * 2, ringR * 2, 90 - fromDeg, -(nowDeg - fromDeg));
			}
		}

		// Disc pops in on top of the ring
		float pop = easeBack(clamp(t / (float) ICON_MS));
		AffineTransform old = g.getTransform();
		g.translate(cx, cy);
		g.scale(0.5 + 0.5 * pop, 0.5 + 0.5 * pop);
		drawBadge(g, -(DISC_R + 1), -(DISC_R + 1), (DISC_R + 1) * 2);
		g.setTransform(old);
		drawIcon(g, e, t, cx, cy, 0.95, true);

		String count = countLabel(e, nowMs);
		if (!count.isEmpty() && t > FILL_FROM)
		{
			// Centred under the disc, or, when wider than the medallion, kept inside the overlay's right edge so a
			// medallion snapped to the side of the screen doesn't lose the end of it
			int countW = g.getFontMetrics(small).stringWidth(count);
			int countX = Math.min(cx - countW / 2, width - 1 - countW);
			Color countColor = lowTime(e, nowMs) ? RED : isComplete(e) && t > fillEnd(e) ? EventPopup.GREEN : WHITE;
			withAlpha(g, phase(t, FILL_FROM, 300), () -> text(g, small, count, countX, height - 1, countColor));
		}

		java.awt.geom.Area foil = new java.awt.geom.Area(new java.awt.geom.Ellipse2D.Float(cx - outer, cy - outer,
			medSize, medSize));
		if (labelOpen > 0f)
		{
			int shown = Math.round(labelW * labelOpen);
			foil.add(new java.awt.geom.Area(new Rectangle(LABEL_ROOM - shown, (medSize - labelH) / 2, shown, labelH)));
		}
		drawFoil(g, e, t, foil);
		return new Dimension(width, height);
	}

	/**
	 * How far P2's label should be out at t: slides out, then tucks away unless the popup is hovered.
	 */
	private static float labelTarget(long t, boolean holding)
	{
		float in = phase(t, LABEL_FROM, LABEL_MS);
		float out = holding ? 0f : phase(t, LABEL_HIDE, LABEL_MS);
		return in * (1f - out);
	}

	// ---------------------------------------------------------------- P2 helpers

	/**
	 * Progress as fractions {before, after} of the goal, or null when the popup has none to show. A count past its
	 * goal, such as a drop goal gone dry, shows as full.
	 */
	private static float[] progress(EventPopup e, long nowMs)
	{
		switch (e.kind)
		{
			case SEGMENTS:
			case BAR:
				return new float[]{clamp((float) (e.from / e.of)), clamp((float) (e.to / e.of))};
			case ICONS:
				return new float[]{Math.min(1f, count(e.litBefore) / (float) e.need),
					Math.min(1f, count(e.litAfter) / (float) e.need)};
			case TIMER:
				// Drains as the time passes: what's left is the time left
				float left = timerLeft(e, nowMs);
				return new float[]{left, left};
			default:
				return null;
		}
	}

	/**
	 * 0 to 1: how much of a timer is left.
	 */
	private static float timerLeft(EventPopup e, long nowMs)
	{
		long total = e.endsAt - e.startedAt;
		return total <= 0 ? 0f : clamp((e.endsAt - nowMs) / (float) total);
	}

	/**
	 * Whether a timer is in its last tenth, when it's fully red and its time left turns red too.
	 */
	private static boolean lowTime(EventPopup e, long nowMs)
	{
		return e.kind == EventPopup.Kind.TIMER && timerLeft(e, nowMs) < 0.1f;
	}

	/**
	 * A timer's colours, top and bottom, for the share of time left: green down to half, blending to yellow by a
	 * quarter, then to red by the last tenth.
	 */
	private static Color[] timerColors(float left)
	{
		if (left >= 0.5f)
		{
			return new Color[]{DONE_TOP, DONE_BOTTOM};
		}
		if (left >= 0.25f)
		{
			float k = (0.5f - left) / 0.25f;
			return new Color[]{mix(DONE_TOP, FILL_TOP, k), mix(DONE_BOTTOM, FILL_BOTTOM, k)};
		}
		float k = (0.25f - left) / 0.15f;
		return new Color[]{mix(FILL_TOP, RED_TOP, k), mix(FILL_BOTTOM, RED_BOTTOM, k)};
	}

	private static String countLabel(EventPopup e, long nowMs)
	{
		switch (e.kind)
		{
			case SEGMENTS:
			case BAR:
				return e.label != null ? e.label : NUMBERS.format(e.to) + "/" + NUMBERS.format(e.of);
			case ICONS:
				return e.label != null ? e.label : Math.min(count(e.litAfter), e.need) + "/" + e.need;
			case TIMER:
				return timeLeft(e, nowMs);
			case RANK:
				return e.rankTo;
			default:
				return "";
		}
	}

	/**
	 * The change shown on the main line. A set shows how many items are still needed ("1 to go"), or "Complete!".
	 */
	static String delta(EventPopup e)
	{
		if (e.kind != EventPopup.Kind.ICONS)
		{
			return e.delta;
		}
		int left = e.need - count(e.litAfter);
		return left > 0 ? left + " to go" : "Complete!";
	}

	private static String timeLeft(EventPopup e, long nowMs)
	{
		long left = Math.max(0, (e.endsAt - nowMs + 999) / 1000);
		return left >= 3600 ? String.format("%d:%02d:%02d", left / 3600, left / 60 % 60, left % 60)
			: String.format("%d:%02d", left / 60, left % 60);
	}

	/**
	 * A value part way from one count to another. Whole counts stay whole, so a bar of kills never shows 36.4.
	 */
	private static double between(double from, double to, float fill)
	{
		double value = from + (to - from) * fill;
		return from == Math.rint(from) && to == Math.rint(to) ? Math.rint(value) : value;
	}

	/**
	 * How many of a bar's width pixels are filled part way from one count to another. Unlike between(), it doesn't
	 * round to whole counts, so the bar grows smoothly. Past the goal the bar is just full.
	 */
	static int fillWidth(double from, double to, double of, float fill, int width)
	{
		return Math.round(width * clamp((float) ((from + (to - from) * fill) / of)));
	}

	private static int count(boolean[] values)
	{
		return (int) IntStream.range(0, values.length).filter(i -> values[i]).count();
	}

	/**
	 * A round badge whose colours come from the game's border and background sprites, so it follows resource packs.
	 */
	private void drawBadge(Graphics2D g, int x, int y, int size)
	{
		Color edge = spriteColor(SpriteID.V2BordersSlim.HORIZONTAL_A, new Color(0x5a5146));
		Color fill = spriteColor(SpriteID.TRADEBACKING_DARK, new Color(0x2b2620));
		g.setColor(Color.BLACK);
		g.fillOval(x, y, size, size);
		g.setColor(edge);
		g.fillOval(x + 1, y + 1, size - 2, size - 2);
		g.setColor(Color.BLACK);
		g.fillOval(x + 3, y + 3, size - 6, size - 6);
		g.setPaint(new java.awt.RadialGradientPaint(x + size / 2f, y + size / 2.2f, size / 2f,
			new float[]{0f, 1f}, new Color[]{mix(fill, Color.WHITE, 0.06f), mix(fill, Color.BLACK, 0.35f)}));
		g.fillOval(x + 4, y + 4, size - 8, size - 8);
	}

	/**
	 * The popup's item centred on a point, popping in, with its celebration outline. fadeIn also fades it in over
	 * the first 150 ms, for the medallion, where the item has no slot to land in.
	 */
	private void drawIcon(Graphics2D g, EventPopup e, long t, int cx, int cy, double size, boolean fadeIn)
	{
		BufferedImage icon = e.itemId >= 0 ? itemImages.get(e.itemId, e.itemQuantity) : null;
		if (icon == null || t < ICON_FROM)
		{
			return;
		}
		float p = easeBack(clamp((t - ICON_FROM) / (float) ICON_MS));
		AffineTransform old = g.getTransform();
		g.translate(cx, cy);
		g.scale(size * (0.6 + 0.4 * p), size * (0.6 + 0.4 * p));
		Runnable draw = () ->
		{
			drawOutline(g, e, t, icon);
			g.drawImage(icon, -icon.getWidth() / 2, -icon.getHeight() / 2, null);
		};
		if (fadeIn)
		{
			withAlpha(g, clamp((t - ICON_FROM) / 150f), draw);
		}
		else
		{
			draw.run();
		}
		g.setTransform(old);
	}

	// ---------------------------------------------------------------- celebration

	/**
	 * Whether this popup gets the celebration: one the endpoint marked complete, with the Celebration setting not off.
	 * Only the endpoint knows a goal is done: a drop goal's bar is full long before the drop.
	 */
	private boolean celebrating(EventPopup e)
	{
		return celebration != PostiePeteConfig.Celebration.OFF && e.complete;
	}

	private boolean slowFill(EventPopup e)
	{
		return celebration == PostiePeteConfig.Celebration.FULL && celebrating(e);
	}

	/**
	 * When the bar is full, which is also the moment of the burst.
	 */
	private long fillEnd(EventPopup e)
	{
		return FILL_FROM + (slowFill(e) ? SLOW_FILL_MS : FILL_MS);
	}

	private long sinceBurst(EventPopup e, long t)
	{
		return t - fillEnd(e);
	}

	/**
	 * The content's clock: for a Full celebration it stands still for the hitstop when the bar snaps full.
	 */
	private long celebrationTime(EventPopup e, long t)
	{
		if (!slowFill(e))
		{
			return t;
		}
		long hit = fillEnd(e);
		if (t < hit)
		{
			return t;
		}
		return t < hit + HITSTOP_MS ? hit : t - HITSTOP_MS;
	}

	/**
	 * 0 to 1: how full the part added this time is. A Full celebration creeps most of the way, then snaps full.
	 */
	private float fillProgress(EventPopup e, long t)
	{
		if (!slowFill(e))
		{
			return phase(t, FILL_FROM, FILL_MS);
		}
		float f = clamp((t - FILL_FROM) / (float) SLOW_FILL_MS);
		return f < 0.85f ? 0.8f * ease(f / 0.85f) : 0.8f + 0.2f * ease((f - 0.85f) / 0.15f);
	}

	/**
	 * A pulsing gold outline around the item, drawn where the item is (Full and Subtle).
	 */
	private void drawOutline(Graphics2D g, EventPopup e, long t, BufferedImage icon)
	{
		if (!celebrating(e))
		{
			return;
		}
		long b = sinceBurst(e, t);
		if (b < 0)
		{
			return;
		}
		float pulse = b < 1800 ? 0.65f + 0.35f * (float) Math.cos(b / 170.0) : 0.8f;
		BufferedImage glow = outlined(icon);
		withAlpha(g, phase(b, 0, 200) * pulse,
			() -> g.drawImage(glow, -icon.getWidth() / 2 - 2, -icon.getHeight() / 2 - 2, null));
	}

	/**
	 * A two-pixel outline of an image's shape: solid next to the item, fainter one pixel further out.
	 */
	private static BufferedImage outline(BufferedImage src)
	{
		int w = src.getWidth();
		int h = src.getHeight();
		BufferedImage out = new BufferedImage(w + 4, h + 4, BufferedImage.TYPE_INT_ARGB);
		int solid = (0xff << 24) | (OUTLINE.getRGB() & 0xffffff);
		int faint = (0x70 << 24) | (OUTLINE.getRGB() & 0xffffff);
		for (int y = 0; y < h + 4; y++)
		{
			for (int x = 0; x < w + 4; x++)
			{
				int sx = x - 2;
				int sy = y - 2;
				if (opaque(src, sx, sy))
				{
					continue;
				}
				int near = 3;
				for (int dy = -2; dy <= 2 && near > 1; dy++)
				{
					for (int dx = -2; dx <= 2; dx++)
					{
						if (opaque(src, sx + dx, sy + dy))
						{
							near = Math.min(near, Math.max(Math.abs(dx), Math.abs(dy)));
						}
					}
				}
				if (near == 1)
				{
					out.setRGB(x, y, solid);
				}
				else if (near == 2)
				{
					out.setRGB(x, y, faint);
				}
			}
		}
		return out;
	}

	private static boolean opaque(BufferedImage img, int x, int y)
	{
		return x >= 0 && y >= 0 && x < img.getWidth() && y < img.getHeight() && (img.getRGB(x, y) >>> 24) > 40;
	}

	/**
	 * One light sweep across the popup, like the sheen on a foil card (Full and Subtle).
	 */
	private void drawFoil(Graphics2D g, EventPopup e, long t, Shape area)
	{
		if (!celebrating(e))
		{
			return;
		}
		long b = sinceBurst(e, t) - FOIL_FROM;
		if (b < 0 || b > FOIL_MS)
		{
			return;
		}
		Rectangle r = area.getBounds();
		float p = easeInOut(b / (float) FOIL_MS);
		int band = 48;
		int slant = 16;
		int cx = r.x - band + Math.round((r.width + band * 2) * p);
		Shape clip = g.getClip();
		g.clip(area);
		Polygon sheen = new Polygon(
			new int[]{cx - band / 2 + slant, cx + band / 2 + slant, cx + band / 2 - slant, cx - band / 2 - slant},
			new int[]{r.y, r.y, r.y + r.height, r.y + r.height}, 4);
		g.setPaint(new GradientPaint(cx - band / 2f, 0, new Color(255, 250, 225, 0), cx, 0,
			new Color(255, 250, 225, 120), true));
		g.fill(sheen);
		g.setClip(clip);
	}

	private boolean showRank(EventPopup e)
	{
		return celebrating(e) && e.completeLine != null;
	}

	private int rankWidth(Graphics2D g, EventPopup e, Font font)
	{
		return showRank(e) ? g.getFontMetrics(font).stringWidth(e.completeLine) + 11 : 0;
	}

	/**
	 * A line of text that, on a celebration with a rank line, slides up and out as the rank line slides in.
	 */
	private void drawSwap(Graphics2D g, EventPopup e, long t, Font font, String oldText, Color oldColor, int x,
		int baseline, boolean alignRight)
	{
		float p = showRank(e) ? phase(sinceBurst(e, t), RANK_FROM, RANK_MS) : 0f;
		if (p <= 0f)
		{
			drawAligned(g, font, oldText, x, baseline, oldColor, alignRight);
			return;
		}
		Shape clip = g.getClip();
		g.clipRect(-2000, baseline - 11, 6000, 15);
		int shift = Math.round(p * 13f);
		withAlpha(g, 1f - p, () -> drawAligned(g, font, oldText, x, baseline - shift, oldColor, alignRight));
		int textW = g.getFontMetrics(font).stringWidth(e.completeLine);
		int tx = alignRight ? x - 11 - textW : x;
		int y = baseline + 13 - shift;
		withAlpha(g, p, () ->
		{
			text(g, font, e.completeLine, tx, y, EventPopup.GREEN);
			upArrow(g, tx + textW + 3, y - 4);
		});
		g.setClip(clip);
	}

	private static void drawAligned(Graphics2D g, Font font, String s, int x, int y, Color color, boolean alignRight)
	{
		if (alignRight)
		{
			textRight(g, font, s, x, y, color);
		}
		else
		{
			text(g, font, s, x, y, color);
		}
	}

	private static void upArrow(Graphics2D g, int x, int y)
	{
		Polygon arrow = new Polygon(new int[]{x, x + 8, x + 4}, new int[]{y + 3, y + 3, y - 3}, 3);
		g.setColor(SHADOW);
		g.translate(1, 1);
		g.fillPolygon(arrow);
		g.translate(-1, -1);
		g.setColor(EventPopup.GREEN);
		g.fillPolygon(arrow);
	}

	/**
	 * The brightest colour in a sprite (the light line of a border), or its middle pixel for a background, from a
	 * resource pack's replacement when one is loaded.
	 */
	private Color spriteColor(int id, Color fallback)
	{
		BufferedImage img = sprite(id);
		if (img == null)
		{
			return fallback;
		}
		if (id == SpriteID.TRADEBACKING_DARK)
		{
			int rgb = img.getRGB(img.getWidth() / 2, img.getHeight() / 2);
			return (rgb >>> 24) == 0 ? fallback : new Color(rgb & 0xffffff);
		}
		Color best = null;
		int bestLum = -1;
		int x = img.getWidth() / 2;
		for (int y = 0; y < img.getHeight(); y++)
		{
			int rgb = img.getRGB(x, y);
			if ((rgb >>> 24) == 0)
			{
				continue;
			}
			int lum = ((rgb >> 16) & 0xff) * 3 + ((rgb >> 8) & 0xff) * 6 + (rgb & 0xff);
			if (lum > bestLum)
			{
				bestLum = lum;
				best = new Color(rgb & 0xffffff);
			}
		}
		return best == null ? fallback : best;
	}

	/**
	 * Whether the progress shows as done (green): marked complete, or every piece or item of a set is in. A bar only
	 * when marked complete, since a full bar can mean a drop goal gone dry.
	 */
	static boolean isComplete(EventPopup e)
	{
		if (e.complete)
		{
			return true;
		}
		switch (e.kind)
		{
			case SEGMENTS:
				return e.to >= e.of;
			case ICONS:
				return count(e.litAfter) >= e.need;
			default:
				return false;
		}
	}

	/**
	 * 0 to 1: how far a completed goal's bar has turned green, once it has finished filling.
	 */
	private float doneMix(EventPopup e, long t)
	{
		return isComplete(e) ? phase(t, fillEnd(e), 300) : 0f;
	}

	private static Color mix(Color a, Color b, float f)
	{
		float k = clamp(f);
		return new Color(
			Math.round(a.getRed() + (b.getRed() - a.getRed()) * k),
			Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * k),
			Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * k));
	}

	private boolean isHovered()
	{
		Rectangle bounds = getBounds();
		net.runelite.api.Point mouse = client.getMouseCanvasPosition();
		return bounds != null && mouse != null && bounds.contains(new Point(mouse.getX(), mouse.getY()));
	}

	// ---------------------------------------------------------------- frame

	private void drawFrame(Graphics2D g, int x, int y, int w, int h, boolean withBackground)
	{
		drawFrame(g, x, y, w, h, withBackground, 0f);
	}

	/**
	 * The frame, turned gold by the tint amount (0 to 1). The gold copy keeps the pieces' own shading, so a resource
	 * pack's frame still looks like itself.
	 */
	private void drawFrame(Graphics2D g, int x, int y, int w, int h, boolean withBackground, float tint)
	{
		BufferedImage background = sprite(SpriteID.TRADEBACKING_DARK);
		BufferedImage tl = sprite(SpriteID.V2BordersSlim.TOP_LEFT);
		BufferedImage tr = sprite(SpriteID.V2BordersSlim.TOP_RIGHT);
		BufferedImage bl = sprite(SpriteID.V2BordersSlim.BOTTOM_LEFT);
		BufferedImage br = sprite(SpriteID.V2BordersSlim.BOTTOM_RIGHT);
		BufferedImage top = sprite(SpriteID.V2BordersSlim.HORIZONTAL_A);
		BufferedImage bottom = sprite(SpriteID.V2BordersSlim.HORIZONTAL_B);
		BufferedImage left = sprite(SpriteID.V2BordersSlim.VERTICAL_A);
		BufferedImage right = sprite(SpriteID.V2BordersSlim.VERTICAL_B);
		boolean haveSprites = background != null && tl != null && tr != null && bl != null && br != null
			&& top != null && bottom != null && left != null && right != null;

		if (plainFrame || !haveSprites)
		{
			if (withBackground)
			{
				g.setColor(new Color(0x2b2620));
				g.fillRect(x, y, w, h);
			}
			g.setColor(new Color(0x0e0c0a));
			g.drawRect(x, y, w - 1, h - 1);
			g.setColor(mix(new Color(0x5a5146), OUTLINE, tint));
			g.drawRect(x + 1, y + 1, w - 3, h - 3);
			return;
		}

		if (withBackground)
		{
			tile(g, background, x, y, w, h);
		}
		drawPieces(g, x, y, w, h, tl, tr, bl, br, top, bottom, left, right);
		if (tint > 0f)
		{
			withAlpha(g, tint, () -> drawPieces(g, x, y, w, h, gold(tl), gold(tr), gold(bl), gold(br), gold(top),
				gold(bottom), gold(left), gold(right)));
		}
	}

	private static void drawPieces(Graphics2D g, int x, int y, int w, int h, BufferedImage tl, BufferedImage tr,
		BufferedImage bl, BufferedImage br, BufferedImage top, BufferedImage bottom, BufferedImage left,
		BufferedImage right)
	{
		// Each corner gets at most a quarter of the frame, so big corners (OSRS Dark 2010's are 32x32) can't spill
		// past a small box; a corner that's cut keeps its outer edge, where the line is
		int tlW = Math.min(tl.getWidth(), w / 2);
		int tlH = Math.min(tl.getHeight(), h / 2);
		int trW = Math.min(tr.getWidth(), w - w / 2);
		int trH = Math.min(tr.getHeight(), h / 2);
		int blW = Math.min(bl.getWidth(), w / 2);
		int blH = Math.min(bl.getHeight(), h - h / 2);
		int brW = Math.min(br.getWidth(), w - w / 2);
		int brH = Math.min(br.getHeight(), h - h / 2);

		tile(g, top, x + tlW, y, w - tlW - trW, top.getHeight());
		tile(g, bottom, x + blW, y + h - bottom.getHeight(), w - blW - brW, bottom.getHeight());
		tile(g, left, x, y + tlH, left.getWidth(), h - tlH - blH);
		tile(g, right, x + w - right.getWidth(), y + trH, right.getWidth(), h - trH - brH);
		corner(g, tl, x, y, tlW, tlH, false, false);
		corner(g, tr, x + w - trW, y, trW, trH, true, false);
		corner(g, bl, x, y + h - blH, blW, blH, false, true);
		corner(g, br, x + w - brW, y + h - brH, brW, brH, true, true);
	}

	private BufferedImage gold(BufferedImage piece)
	{
		return goldPieces.computeIfAbsent(piece, ToastOverlay::goldTinted);
	}

	/**
	 * A gold copy of a border piece: each pixel's brightness, relative to the piece's brightest pixel, scales the
	 * gold, so the light line turns full gold and black stays black. Alpha is kept.
	 */
	static BufferedImage goldTinted(BufferedImage src)
	{
		int max = Arrays.stream(argb(src)).filter(p -> (p >>> 24) != 0).map(ToastOverlay::luminance)
			.reduce(1, Math::max);
		return recoloured(src, p ->
		{
			float k = Math.min(1f, luminance(p) / (float) max);
			return (p & 0xff000000) | (Math.round(OUTLINE.getRed() * k) << 16)
				| (Math.round(OUTLINE.getGreen() * k) << 8) | Math.round(OUTLINE.getBlue() * k);
		});
	}

	private static int luminance(int argb)
	{
		return Math.round(((argb >> 16) & 0xff) * 0.3f + ((argb >> 8) & 0xff) * 0.59f + (argb & 0xff) * 0.11f);
	}

	/**
	 * Draws the part of a corner piece that fits in w x h, taken from the side that touches the frame's outer edge.
	 */
	private static void corner(Graphics2D g, BufferedImage img, int x, int y, int w, int h, boolean right,
		boolean bottom)
	{
		if (w <= 0 || h <= 0)
		{
			return;
		}
		int sx = right ? img.getWidth() - w : 0;
		int sy = bottom ? img.getHeight() - h : 0;
		g.drawImage(img, x, y, x + w, y + h, sx, sy, sx + w, sy + h, null);
	}

	private static void tile(Graphics2D g, BufferedImage img, int x, int y, int w, int h)
	{
		if (w <= 0 || h <= 0)
		{
			return;
		}
		g.setPaint(new TexturePaint(img, new Rectangle(x, y, img.getWidth(), img.getHeight())));
		g.fillRect(x, y, w, h);
	}

	/**
	 * A sprite as an image: the resource pack's replacement if one is loaded, else the game's own. Null with the
	 * Plain frame, which uses no sprites. The game decodes a sprite from its cache on every getSprites call, so
	 * the image is kept until a resource pack swaps the sprite.
	 */
	private BufferedImage sprite(int id)
	{
		if (plainFrame)
		{
			return null;
		}
		Map<Integer, SpritePixels> overrides = client.getSpriteOverrides();
		SpritePixels override = overrides == null ? null : overrides.get(id);
		if (spriteImage.containsKey(id) && spriteSource.get(id) == override)
		{
			return spriteImage.get(id);
		}
		SpritePixels pixels = override;
		if (pixels == null)
		{
			SpritePixels[] sprites = client.getSprites(client.getIndexSprites(), id, 0);
			pixels = sprites == null || sprites.length == 0 ? null : sprites[0];
		}
		if (pixels == null)
		{
			return null;
		}
		BufferedImage image = pixels.toBufferedImage();
		spriteSource.put(id, override);
		spriteImage.put(id, isBorderPiece(id) ? trimmed(image) : image);
		return spriteImage.get(id);
	}

	private static boolean isBorderPiece(int id)
	{
		return id == SpriteID.V2BordersSlim.TOP_LEFT || id == SpriteID.V2BordersSlim.TOP_RIGHT
			|| id == SpriteID.V2BordersSlim.BOTTOM_LEFT || id == SpriteID.V2BordersSlim.BOTTOM_RIGHT
			|| id == SpriteID.V2BordersSlim.HORIZONTAL_A || id == SpriteID.V2BordersSlim.HORIZONTAL_B
			|| id == SpriteID.V2BordersSlim.VERTICAL_A || id == SpriteID.V2BordersSlim.VERTICAL_B;
	}

	/**
	 * The image cut down to its visible pixels. Resource packs often ship border pieces on a larger see-through
	 * canvas, with the line somewhere in the middle (OSRS Dark 2010's edges are 32x32 with a 3 px line 13 px in),
	 * which the frame would otherwise draw inside the popup. The game's own pieces have no padding to cut.
	 */
	static BufferedImage trimmed(BufferedImage image)
	{
		int minX = image.getWidth();
		int minY = image.getHeight();
		int maxX = -1;
		int maxY = -1;
		for (int y = 0; y < image.getHeight(); y++)
		{
			for (int x = 0; x < image.getWidth(); x++)
			{
				if ((image.getRGB(x, y) >>> 24) != 0)
				{
					minX = Math.min(minX, x);
					minY = Math.min(minY, y);
					maxX = Math.max(maxX, x);
					maxY = Math.max(maxY, y);
				}
			}
		}
		if (maxX < 0 || (minX == 0 && minY == 0 && maxX == image.getWidth() - 1 && maxY == image.getHeight() - 1))
		{
			return image;
		}
		BufferedImage out = new BufferedImage(maxX - minX + 1, maxY - minY + 1, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.drawImage(image, -minX, -minY, null);
		g.dispose();
		return out;
	}

	// ---------------------------------------------------------------- shared content

	private static final int SLOT = 48;

	private void drawSlot(Graphics2D g, EventPopup e, long t, int sy)
	{
		int sx = 10;
		int size = SLOT;
		g.setColor(new Color(0, 0, 0, 90));
		g.fillRect(sx + 2, sy + 2, size - 4, size - 4);
		drawFrame(g, sx, sy, size, size, false);

		// Soft glow that fades after the icon lands
		float glow = 1f - clamp((t - ICON_FROM - ICON_MS) / 900f);
		if (t > ICON_FROM && glow > 0)
		{
			withAlpha(g, glow * 0.3f, () ->
			{
				g.setColor(e.accent);
				g.fillRect(sx + 3, sy + 3, size - 6, size - 6);
			});
		}

		drawIcon(g, e, t, sx + size / 2, sy + size / 2, 1.0, false);
	}

	/**
	 * B1's lines, each cut to the width it has. The delta sits at the right of the main line, or of the title when
	 * there is no main line.
	 */
	private void drawText(Graphics2D g, EventPopup e, long t, Layout l)
	{
		Font bold = FontManager.getRunescapeBoldFont();
		Font regular = FontManager.getRunescapeFont();
		Font small = FontManager.getRunescapeSmallFont();
		int room = RIGHT - l.x;
		String delta = delta(e);
		int deltaW = delta.isEmpty() ? 0 : g.getFontMetrics(bold).stringWidth(delta) + 8;
		int deltaY = l.mainY >= 0 ? l.mainY : l.titleY;

		if (l.titleY >= 0)
		{
			int titleRoom = room - (l.mainY < 0 ? deltaW : 0);
			text(g, bold, fit(g, bold, e.title, titleRoom), l.x, l.titleY, e.accent);

			// Meta, top right, only when it fits next to the title
			boolean metaFits = !e.meta.isEmpty() && g.getFontMetrics(bold).stringWidth(e.title) + 10
				+ g.getFontMetrics(small).stringWidth(e.meta) <= titleRoom;
			if (metaFits)
			{
				textRight(g, small, e.meta, RIGHT, l.titleY - 2, e.metaColor);
			}
		}
		if (l.mainY >= 0)
		{
			text(g, regular, fit(g, regular, e.main, room - deltaW), l.x, l.mainY, e.mainColor);
		}
		if (l.detailY >= 0)
		{
			drawSwap(g, e, t, small, fit(g, small, e.detail, room), e.detailColor, l.x, l.detailY, false);
		}

		// The change rises in
		if (!delta.isEmpty() && t > DELTA_FROM)
		{
			float p = phase(t, DELTA_FROM, DELTA_MS);
			withAlpha(g, p, () -> textRight(g, bold, delta, RIGHT, deltaY + Math.round((1f - p) * 6f),
				e.deltaColor));
		}
	}

	/**
	 * The text, cut short with "..." when it's wider than the space it has.
	 */
	private static String fit(Graphics2D g, Font font, String s, int width)
	{
		FontMetrics fm = g.getFontMetrics(font);
		if (fm.stringWidth(s) <= width)
		{
			return s;
		}
		int end = s.length();
		while (end > 0 && fm.stringWidth(s.substring(0, end).trim() + "...") > width)
		{
			end--;
		}
		return end == 0 ? "" : s.substring(0, end).trim() + "...";
	}

	// ---------------------------------------------------------------- bottom rows

	private static final int ROW_H = 7;
	private static final int ICON_BOX = 30;

	private void drawSegments(Graphics2D g, EventPopup e, long t, float fill, Layout l)
	{
		int total = (int) e.of;
		int from = (int) e.from;
		int to = (int) e.to;
		int gap = 3;
		int width = rowWidth(g, l, e.label != null ? e.label : to + "/" + total);
		int segment = (width - gap * (total - 1)) / total;
		// Every piece turns green once the tile is complete
		float m = doneMix(e, t);

		for (int i = 0; i < total; i++)
		{
			int sx = l.x + i * (segment + gap);
			barBack(g, sx, l.rowY, segment, ROW_H);
			boolean isNew = i >= from && i < to;
			float amount = i < from ? 1f : isNew ? fill : 0f;
			int fw = Math.round(segment * amount);
			if (fw > 0)
			{
				barFill(g, sx, l.rowY, fw, ROW_H, isNew, m);
			}
			if (isNew && !celebrating(e))
			{
				shine(g, t, sx, l.rowY, segment, ROW_H);
			}
		}
		String label = e.label != null ? e.label : (fill >= 1f ? to : from) + "/" + total;
		textRight(g, FontManager.getRunescapeSmallFont(), label, RIGHT, l.rowY + ROW_H,
			fill >= 1f && to == total ? EventPopup.GREEN : WHITE);
	}

	private void drawBar(Graphics2D g, EventPopup e, long t, float fill, Layout l)
	{
		int width = rowWidth(g, l, e.label != null ? e.label : NUMBERS.format(e.to) + "/" + NUMBERS.format(e.of));
		barBack(g, l.x, l.rowY, width, ROW_H);

		// Past the goal (a drop goal gone dry) the bar is just full
		int before = Math.round(width * clamp((float) (e.from / e.of)));
		// The label counts in whole steps, but the bar grows smoothly, so a goal of only a few steps doesn't jump
		double value = between(e.from, e.to, fill);
		int now = fillWidth(e.from, e.to, e.of, fill, width);
		float m = doneMix(e, t);
		if (before > 0)
		{
			barFill(g, l.x, l.rowY, before, ROW_H, false, m);
		}
		// The new part stays brighter, and is at least 2px so a single kill still shows
		int added = Math.max(now - before, fill > 0 ? 2 : 0);
		if (added > 0)
		{
			barFill(g, l.x + before, l.rowY, added, ROW_H, true, m);
		}
		if (!celebrating(e))
		{
			shine(g, t, l.x, l.rowY, Math.max(now, before + added), ROW_H);
		}

		String label = e.label != null ? e.label : NUMBERS.format(value) + "/" + NUMBERS.format(e.of);
		textRight(g, FontManager.getRunescapeSmallFont(), label, RIGHT, l.rowY + ROW_H, WHITE);
	}

	private static final int ICON_GAP = 4;

	/**
	 * The set as a row of boxes. Items still needed are greyed out, the new one glows briefly, and once the goal is
	 * met the boxes that aren't needed any more fade. A set too long for the row shows the items obtained
	 * first, then a "+N" box for the rest.
	 */
	private void drawIcons(Graphics2D g, EventPopup e, long t, Layout l)
	{
		Font bold = FontManager.getRunescapeBoldFont();
		int box = ICON_BOX;
		int y = l.rowY - 1;
		int count = (int) IntStream.range(0, e.icons.length).filter(i -> lit(e, i, t)).count();
		boolean done = count >= e.need;
		String finalLabel = e.label != null ? e.label : e.need + "/" + e.need;
		int avail = RIGHT - l.x - g.getFontMetrics(bold).stringWidth(finalLabel) - 8;
		int[] order = iconOrder(e, avail);

		for (int j = 0; j < order.length; j++)
		{
			int i = order[j];
			int bx = l.x + j * (box + ICON_GAP);
			boolean isNew = e.litAfter[i] && !e.litBefore[i];
			boolean lit = lit(e, i, t);
			float boxAlpha = done && !lit ? 0.3f : 1f;
			// The new drop's box turns gold as it lands, then fades back
			float tint = isNew && t > FILL_FROM ? clamp((t - FILL_FROM) / 120f)
				* (1f - clamp((t - FILL_FROM - ICON_MS) / 900f)) : 0f;
			withAlpha(g, boxAlpha, () -> iconBox(g, bx, y, box, tint));

			BufferedImage img = itemImages.get(e.icons[i], 1);
			if (img != null)
			{
				BufferedImage shown = lit ? img : greyed(e.icons[i], img);
				float pop = isNew ? easeBack(clamp((t - FILL_FROM) / (float) ICON_MS)) : 1f;
				double scale = 0.75 * (lit && isNew ? 0.6 + 0.4 * pop : 1.0);
				int cx = bx + box / 2;
				int cy = y + box / 2;
				withAlpha(g, lit ? 1f : 0.6f * boxAlpha, () ->
				{
					AffineTransform old = g.getTransform();
					g.translate(cx, cy);
					g.scale(scale, scale);
					g.drawImage(shown, -shown.getWidth() / 2, -shown.getHeight() / 2, null);
					g.setTransform(old);
				});
			}
		}

		int more = e.icons.length - order.length;
		if (more > 0)
		{
			boolean hiddenLit = IntStream.range(0, e.icons.length)
				.anyMatch(i -> lit(e, i, t) && Arrays.stream(order).noneMatch(shown -> shown == i));
			int bx = l.x + order.length * (box + ICON_GAP);
			String plus = "+" + more;
			Font small = FontManager.getRunescapeSmallFont();
			withAlpha(g, done && !hiddenLit ? 0.3f : 1f, () ->
			{
				iconBox(g, bx, y, box, 0f);
				text(g, small, plus, bx + box / 2 - g.getFontMetrics(small).stringWidth(plus) / 2, y + box / 2 + 4,
					MORE_TEXT);
			});
		}

		String label = e.label != null ? e.label : Math.min(count, e.need) + "/" + e.need;
		textRight(g, bold, label, RIGHT, y + 20, done ? EventPopup.GREEN : WHITE);
	}

	/**
	 * An item box. Tint (0 to 1) turns its frame gold and warms its background.
	 */
	private void iconBox(Graphics2D g, int x, int y, int box, float tint)
	{
		g.setColor(new Color(Math.round(BOX_WARM.getRed() * tint), Math.round(BOX_WARM.getGreen() * tint),
			Math.round(BOX_WARM.getBlue() * tint), Math.round(110 + 50 * tint)));
		g.fillRect(x, y, box, box);
		drawFrame(g, x, y, box, box, false, tint);
	}

	/**
	 * Which of the set's items get a box, in order. All of them when they fit; otherwise the ones obtained (now or
	 * earlier) first, leaving the last slot for the "+N" box.
	 */
	static int[] iconOrder(EventPopup e, int avail)
	{
		int n = e.icons.length;
		if (n * (ICON_BOX + ICON_GAP) - ICON_GAP <= avail)
		{
			return IntStream.range(0, n).toArray();
		}
		int[] order = IntStream.concat(IntStream.range(0, n).filter(i -> e.litAfter[i]),
			IntStream.range(0, n).filter(i -> !e.litAfter[i])).toArray();
		int slots = Math.max(1, (avail + ICON_GAP) / (ICON_BOX + ICON_GAP));
		return Arrays.copyOf(order, slots - 1);
	}

	/**
	 * Whether a set's item shows as obtained at t: had before, or new and landed.
	 */
	private static boolean lit(EventPopup e, int i, long t)
	{
		return e.litBefore[i] || (e.litAfter[i] && t > FILL_FROM);
	}

	/**
	 * A greyscale copy of an item image, kept once the image has loaded (item images can arrive blank and fill in).
	 */
	private BufferedImage greyed(int itemId, BufferedImage src)
	{
		BufferedImage cached = greyImages.get(itemId);
		if (cached != null)
		{
			return cached;
		}
		BufferedImage out = greyscale(src);
		if (loaded(out))
		{
			greyImages.put(itemId, out);
		}
		return out;
	}

	/**
	 * The item's celebration outline, kept once the image has loaded.
	 */
	private BufferedImage outlined(BufferedImage icon)
	{
		BufferedImage cached = outlines.get(icon);
		if (cached != null)
		{
			return cached;
		}
		BufferedImage out = outline(icon);
		if (loaded(icon))
		{
			outlines.put(icon, out);
		}
		return out;
	}

	/**
	 * Whether an image has anything in it. Item images can arrive blank and fill in, so copies of a blank one
	 * aren't kept.
	 */
	private static boolean loaded(BufferedImage img)
	{
		return Arrays.stream(argb(img)).anyMatch(p -> (p >>> 24) != 0);
	}

	static BufferedImage greyscale(BufferedImage src)
	{
		return recoloured(src, p -> (p & 0xff000000) | luminance(p) * 0x010101);
	}

	/**
	 * A copy of an image with every pixel's ARGB passed through a function.
	 */
	private static BufferedImage recoloured(BufferedImage src, IntUnaryOperator f)
	{
		BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		out.setRGB(0, 0, src.getWidth(), src.getHeight(), Arrays.stream(argb(src)).map(f).toArray(), 0, src.getWidth());
		return out;
	}

	/**
	 * An image's pixels as ARGB, row by row.
	 */
	private static int[] argb(BufferedImage img)
	{
		return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
	}

	private void drawRank(Graphics2D g, EventPopup e, long t, Layout l)
	{
		Font bold = FontManager.getRunescapeBoldFont();
		Font small = FontManager.getRunescapeSmallFont();
		int baseline = l.rowY + ROW_H + 2;
		// Room for the wider place, so "100th" doesn't run into the arrow
		FontMetrics fm = g.getFontMetrics(bold);
		int boxW = Math.max(34, Math.max(fm.stringWidth(e.rankFrom), fm.stringWidth(e.rankTo)) + 6);
		float p = phase(t, FILL_FROM, FILL_MS);

		// Old place slides up and out, new place slides up and in, clipped to the row's own height so the old
		// place doesn't slide over the line above
		Shape clip = g.getClip();
		g.clipRect(l.x, baseline - 12, boxW, 14);
		int shift = Math.round(p * 14f);
		withAlpha(g, 1f - p, () -> text(g, bold, e.rankFrom, l.x, baseline - shift, WHITE));
		withAlpha(g, p, () -> text(g, bold, e.rankTo, l.x, baseline + 14 - shift, EventPopup.GREEN));
		g.setClip(clip);

		// Up arrow that bounces once
		int ax = l.x + boxW;
		int bounce = (int) Math.round(Math.sin(clamp((t - FILL_FROM - FILL_MS) / 400f) * Math.PI) * 3);
		int ay = baseline - 4 - bounce;
		withAlpha(g, p, () -> upArrow(g, ax, ay));

		textRight(g, small, fit(g, small, e.sub, RIGHT - ax - 16), RIGHT, baseline, EventPopup.MUTED);
	}

	private void drawTimer(Graphics2D g, EventPopup e, long nowMs, Layout l)
	{
		Font small = FontManager.getRunescapeSmallFont();
		String label = timeLeft(e, nowMs) + " left";
		int width = rowWidth(g, l, "0:00:00 left");
		barBack(g, l.x, l.rowY, width, ROW_H);
		// Drains as the time passes, smoothly between seconds, turning from green through yellow to red
		float left = timerLeft(e, nowMs);
		Color[] colors = timerColors(left);
		barFill(g, l.x, l.rowY, Math.round(width * left), ROW_H, colors[0], colors[1]);
		textRight(g, small, label, RIGHT, l.rowY + ROW_H, lowTime(e, nowMs) ? RED : WHITE);
	}

	// ---------------------------------------------------------------- drawing helpers

	private static void barBack(Graphics2D g, int x, int y, int w, int h)
	{
		g.setColor(BAR_EDGE);
		g.fillRect(x - 1, y - 1, w + 2, h + 2);
		g.setColor(BAR_BACK);
		g.fillRect(x, y, w, h);
	}

	/**
	 * Progress fill in the shared colours: gold for what was there before, brighter for the part added this time,
	 * both turning green as doneMix goes from 0 to 1.
	 */
	private static void barFill(Graphics2D g, int x, int y, int w, int h, boolean isNew, float doneMix)
	{
		barFill(g, x, y, w, h, fillTop(isNew, doneMix),
			mix(isNew ? NEW_BOTTOM : FILL_BOTTOM, DONE_BOTTOM, doneMix));
	}

	/**
	 * The top colour of a progress fill, which is also the medallion ring's colour.
	 */
	private static Color fillTop(boolean isNew, float doneMix)
	{
		return mix(isNew ? NEW_TOP : FILL_TOP, DONE_TOP, doneMix);
	}

	private static void barFill(Graphics2D g, int x, int y, int w, int h, Color top, Color bottom)
	{
		if (w <= 0)
		{
			return;
		}
		g.setPaint(new GradientPaint(0, y, top, 0, y + h, bottom));
		g.fillRect(x, y, w, h);
		g.setColor(new Color(255, 245, 210, 120));
		g.drawLine(x, y, x + w - 1, y);
	}

	private static void shine(Graphics2D g, long t, int x, int y, int w, int h)
	{
		long from = FILL_FROM + FILL_MS - 120;
		if (t < from || t > from + SHINE_MS || w <= 0)
		{
			return;
		}
		float s = clamp((t - from) / (float) SHINE_MS);
		int band = 16;
		int bx = x - band + Math.round((w + band) * s);
		Shape clip = g.getClip();
		g.clipRect(x, y, w, h);
		g.setPaint(new GradientPaint(bx, 0, new Color(255, 255, 255, 0), bx + band / 2f, 0,
			new Color(255, 255, 255, 210), true));
		g.fillRect(bx, y, band, h);
		g.setClip(clip);
	}

	/**
	 * How wide a progress row's bar can be, leaving room at the right for its widest label.
	 */
	private static int rowWidth(Graphics2D g, Layout l, String widestLabel)
	{
		return RIGHT - l.x - g.getFontMetrics(FontManager.getRunescapeSmallFont()).stringWidth(widestLabel) - 8;
	}

	private static void text(Graphics2D g, Font font, String s, int x, int y, Color color)
	{
		g.setFont(font);
		g.setColor(SHADOW);
		g.drawString(s, x + 1, y + 1);
		g.setColor(color);
		g.drawString(s, x, y);
	}

	private static void textRight(Graphics2D g, Font font, String s, int right, int y, Color color)
	{
		text(g, font, s, right - g.getFontMetrics(font).stringWidth(s), y, color);
	}

	private static void withAlpha(Graphics2D g, float alpha, Runnable draw)
	{
		Composite c = g.getComposite();
		float base = c instanceof AlphaComposite ? ((AlphaComposite) c).getAlpha() : 1f;
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, base * clamp(alpha)));
		draw.run();
		g.setComposite(c);
	}

	// ---------------------------------------------------------------- easing

	/**
	 * 0 to 1, eased: how far an animation that starts at from and lasts ms has got by t.
	 */
	private static float phase(long t, long from, long ms)
	{
		return ease(clamp((t - from) / (float) ms));
	}

	private static float clamp(float v)
	{
		return v < 0f ? 0f : v > 1f ? 1f : v;
	}

	private static float ease(float v)
	{
		float inv = 1f - v;
		return 1f - inv * inv * inv;
	}

	private static float easeInOut(float v)
	{
		float c = clamp(v);
		return c < 0.5f ? 4f * c * c * c : 1f - (float) Math.pow(-2f * c + 2f, 3) / 2f;
	}

	private static float easeBack(float v)
	{
		float c1 = 1.70158f;
		float c3 = c1 + 1f;
		float m = v - 1f;
		return 1f + c3 * m * m * m + c1 * m * m;
	}
}
