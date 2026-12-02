package com.postiepete;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/**
 * A popup an endpoint asks the plugin to show, read from the {@code popups} array of its response to an event. Every
 * part is optional apart from needing a title or a main line: whatever is left out isn't drawn. The endpoint is the
 * player's own choice and could be anyone's, so everything is checked and cut to size here.
 */
final class EventPopup
{
	enum Kind
	{
		NONE,
		// Pieces of a whole, e.g. 2 of 3 Bandos pieces
		SEGMENTS,
		// A count towards a target, e.g. 37 of 50 kills
		BAR,
		// Which items of a set are in, e.g. any 3 Nex uniques
		ICONS,
		// A place on a leaderboard changing
		RANK,
		// Time left in something timed
		TIMER
	}

	static final Color ORANGE = new Color(0xff981f);
	static final Color GREEN = new Color(0x0dc10d);
	static final Color YELLOW = new Color(0xffff00);
	static final Color MUTED = new Color(0xb8aa8e);
	static final Color WHITE = Color.WHITE;

	static final int MAX_POPUPS = 3;
	static final int MAX_TEXT = 40;
	static final int MAX_SEGMENTS = 20;
	static final int MAX_ICONS = 20;

	private static final Pattern HEX_COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

	String key;
	String title = "";
	// The title's colour, and the glow behind the item
	Color accent = ORANGE;
	String meta = "";
	Color metaColor = MUTED;
	String main = "";
	Color mainColor = WHITE;
	String delta = "";
	Color deltaColor = GREEN;
	String detail = "";
	Color detailColor = YELLOW;
	int itemId = -1;
	int itemQuantity = 1;
	// A goal reached: celebrated, with the line shown in place of the detail once it is
	boolean complete;
	String completeLine;

	Kind kind = Kind.NONE;
	// SEGMENTS and BAR: from, to, of
	double from;
	double to;
	double of;
	// Replaces the count the progress row would otherwise show
	String label;
	// RANK
	String rankFrom = "";
	String rankTo = "";
	String sub = "";
	// ICONS: item IDs, and which were in before and after
	int[] icons = new int[0];
	boolean[] litBefore = new boolean[0];
	boolean[] litAfter = new boolean[0];
	int need;
	// TIMER: epoch milliseconds. startedAt is 0 when not sent: the bar then starts full.
	long endsAt;
	long startedAt;

	static final class Parsed
	{
		final List<EventPopup> popups;
		final List<String> warnings;

		Parsed(List<EventPopup> popups, List<String> warnings)
		{
			this.popups = popups;
			this.warnings = warnings;
		}
	}

	/**
	 * The popups in an endpoint's response body: the {@code popups} array of a JSON object. Anything else, including
	 * bodies that aren't JSON, gives none.
	 */
	static Parsed fromResponse(Gson gson, String body)
	{
		return parse(gson, body, true);
	}

	/**
	 * The popups in a pasted payload: a single popup, an array of them, or a whole response with a {@code popups}
	 * array. The warnings say what was wrong with it, for the player.
	 */
	static Parsed fromPaste(Gson gson, String body)
	{
		return parse(gson, body, false);
	}

	private static Parsed parse(Gson gson, String body, boolean responseOnly)
	{
		List<String> warnings = new ArrayList<>();
		if (body == null || body.trim().isEmpty())
		{
			if (!responseOnly)
			{
				warnings.add("the payload is empty");
			}
			return new Parsed(Collections.emptyList(), warnings);
		}

		JsonElement root;
		try
		{
			root = gson.fromJson(body, JsonElement.class);
		}
		catch (JsonParseException e)
		{
			warnings.add("not valid JSON: " + jsonError(e));
			return new Parsed(Collections.emptyList(), warnings);
		}

		JsonArray list;
		if (root != null && root.isJsonObject() && root.getAsJsonObject().has("popups"))
		{
			JsonElement popups = root.getAsJsonObject().get("popups");
			if (popups.isJsonNull())
			{
				return new Parsed(Collections.emptyList(), warnings);
			}
			if (!popups.isJsonArray())
			{
				warnings.add("\"popups\" isn't an array");
				return new Parsed(Collections.emptyList(), warnings);
			}
			list = popups.getAsJsonArray();
		}
		else if (responseOnly)
		{
			return new Parsed(Collections.emptyList(), warnings);
		}
		else if (root != null && root.isJsonArray())
		{
			list = root.getAsJsonArray();
		}
		else if (root != null && root.isJsonObject())
		{
			list = new JsonArray();
			list.add(root);
		}
		else
		{
			warnings.add("the payload isn't a JSON object or array");
			return new Parsed(Collections.emptyList(), warnings);
		}

		List<EventPopup> popups = new ArrayList<>();
		for (int i = 0; i < list.size(); i++)
		{
			String where = list.size() > 1 ? "popup " + (i + 1) + ": " : "";
			if (popups.size() == MAX_POPUPS)
			{
				warnings.add("only the first " + MAX_POPUPS + " popups are shown, " + (list.size() - i)
					+ " left out");
				break;
			}
			JsonElement element = list.get(i);
			if (!element.isJsonObject())
			{
				warnings.add(where + "isn't an object, skipped");
				continue;
			}
			EventPopup popup = read(element.getAsJsonObject(), where, warnings);
			if (popup != null)
			{
				popups.add(popup);
			}
		}
		return new Parsed(popups, warnings);
	}

	private static EventPopup read(JsonObject o, String where, List<String> warnings)
	{
		Reader r = new Reader(where, warnings);
		EventPopup p = new EventPopup();

		Text title = r.title(o);
		Text main = r.text(o, "main");
		if (title == null && main == null)
		{
			warnings.add(where + "has neither \"title\" nor \"main\", skipped");
			return null;
		}

		p.key = r.string(o, "key", Integer.MAX_VALUE);
		if (title != null)
		{
			p.title = title.text;
			if (title.color != null)
			{
				p.accent = title.color;
			}
		}
		if (main != null)
		{
			p.main = main.text;
			p.mainColor = main.color != null ? main.color : WHITE;
		}
		Text delta = r.text(o, "delta");
		if (delta != null)
		{
			p.delta = delta.text;
			p.deltaColor = delta.color != null ? delta.color : GREEN;
		}
		Text detail = r.text(o, "detail");
		if (detail != null)
		{
			p.detail = detail.text;
			p.detailColor = detail.color != null ? detail.color : YELLOW;
		}

		JsonObject icon = r.object(o, "icon");
		if (icon != null)
		{
			Integer id = r.integer(icon, "itemId", "icon.itemId");
			if (id == null)
			{
				warnings.add(where + "\"icon\" has no \"itemId\", left out");
			}
			else if (id < 0)
			{
				warnings.add(where + "icon.itemId " + id + " isn't an item, left out");
			}
			else
			{
				p.itemId = id;
				Integer quantity = r.integer(icon, "quantity", "icon.quantity");
				p.itemQuantity = quantity != null && quantity > 0 ? quantity : 1;
			}
		}

		JsonElement complete = o.get("complete");
		if (complete != null && !complete.isJsonNull())
		{
			if (complete.isJsonPrimitive() && complete.getAsJsonPrimitive().isBoolean())
			{
				p.complete = complete.getAsBoolean();
			}
			else if (complete.isJsonObject())
			{
				p.complete = true;
				Text line = r.text(complete.getAsJsonObject(), "line");
				p.completeLine = line == null ? null : line.text;
			}
			else
			{
				warnings.add(where + "\"complete\" should be true or an object, left out");
			}
		}

		JsonObject progress = r.object(o, "progress");
		if (progress != null)
		{
			readProgress(progress, p, r);
		}

		Text meta = r.text(o, "meta");
		if (meta != null)
		{
			p.meta = meta.text;
			p.metaColor = meta.color != null ? meta.color : MUTED;
		}
		return p;
	}

	private static void readProgress(JsonObject o, EventPopup p, Reader r)
	{
		String type = r.string(o, "type", 20);
		if (type == null)
		{
			r.warn("\"progress\" has no \"type\", left out");
			return;
		}
		Text label = r.text(o, "label");
		p.label = label == null ? null : label.text;

		switch (type.toLowerCase(Locale.ROOT))
		{
			case "bar":
			{
				Double from = r.number(o, "from", "progress.from");
				Double to = r.number(o, "to", "progress.to");
				Double of = r.number(o, "of", "progress.of");
				if (to == null || of == null || of <= 0)
				{
					r.warn("a bar needs \"to\" and an \"of\" above 0, progress left out");
					return;
				}
				p.kind = Kind.BAR;
				p.to = Math.max(0, to);
				p.from = Math.max(0, Math.min(from != null ? from : p.to, p.to));
				p.of = of;
				return;
			}
			case "segments":
			{
				Integer from = r.integer(o, "from", "progress.from");
				Integer to = r.integer(o, "to", "progress.to");
				Integer of = r.integer(o, "of", "progress.of");
				if (to == null || of == null || of <= 0)
				{
					r.warn("segments need \"to\" and an \"of\" above 0, progress left out");
					return;
				}
				p.to = Math.max(0, Math.min(to, of));
				p.from = Math.max(0, Math.min(from != null ? from : p.to, p.to));
				p.of = of;
				if (of > MAX_SEGMENTS)
				{
					r.warn("more than " + MAX_SEGMENTS + " segments, drawn as a bar");
					p.kind = Kind.BAR;
				}
				else
				{
					p.kind = Kind.SEGMENTS;
				}
				return;
			}
			case "items":
				readItems(o, p, r);
				return;
			case "rank":
			{
				Text to = r.text(o, "to");
				if (to == null)
				{
					r.warn("a rank needs \"to\", progress left out");
					return;
				}
				Text from = r.text(o, "from");
				Text sub = r.text(o, "sub");
				p.kind = Kind.RANK;
				p.rankTo = to.text;
				p.rankFrom = from != null ? from.text : "";
				p.sub = sub != null ? sub.text : "";
				return;
			}
			case "timer":
			{
				Double endsAt = r.number(o, "endsAt", "progress.endsAt");
				if (endsAt == null)
				{
					r.warn("a timer needs \"endsAt\" (epoch milliseconds), progress left out");
					return;
				}
				Double startedAt = r.number(o, "startedAt", "progress.startedAt");
				p.kind = Kind.TIMER;
				p.endsAt = endsAt.longValue();
				p.startedAt = startedAt != null && startedAt < endsAt ? startedAt.longValue() : 0;
				return;
			}
			default:
				r.warn("progress type \"" + type + "\" isn't known, left out");
		}
	}

	private static void readItems(JsonObject o, EventPopup p, Reader r)
	{
		JsonArray items = r.array(o, "items");
		if (items == null || items.size() == 0)
		{
			r.warn("items needs an \"items\" array, progress left out");
			return;
		}
		List<int[]> read = new ArrayList<>();
		for (JsonElement element : items)
		{
			if (read.size() == MAX_ICONS)
			{
				r.warn("only the first " + MAX_ICONS + " items are shown");
				break;
			}
			if (!element.isJsonObject())
			{
				r.warn("an entry in \"items\" isn't an object, skipped");
				continue;
			}
			JsonObject item = element.getAsJsonObject();
			Integer id = r.integer(item, "itemId", "progress.items[].itemId");
			if (id == null || id < 0)
			{
				r.warn("an entry in \"items\" has no \"itemId\", skipped");
				continue;
			}
			String state = r.string(item, "state", 20);
			int lit;
			if (state == null || "missing".equalsIgnoreCase(state))
			{
				lit = 0;
			}
			else if ("had".equalsIgnoreCase(state))
			{
				lit = 1;
			}
			else if ("new".equalsIgnoreCase(state))
			{
				lit = 2;
			}
			else
			{
				r.warn("item state \"" + state + "\" isn't had, new or missing, taken as missing");
				lit = 0;
			}
			read.add(new int[]{id, lit});
		}
		if (read.isEmpty())
		{
			return;
		}
		p.kind = Kind.ICONS;
		p.icons = new int[read.size()];
		p.litBefore = new boolean[read.size()];
		p.litAfter = new boolean[read.size()];
		for (int i = 0; i < read.size(); i++)
		{
			p.icons[i] = read.get(i)[0];
			p.litBefore[i] = read.get(i)[1] == 1;
			p.litAfter[i] = read.get(i)[1] != 0;
		}
		Integer need = r.integer(o, "need", "progress.need");
		p.need = need != null && need > 0 ? Math.min(need, read.size()) : read.size();
	}

	/**
	 * Leaves out item IDs the game doesn't have. Only the client knows which exist, so this runs apart from parsing.
	 */
	void dropUnknownItems(IntPredicate known, List<String> warnings)
	{
		if (itemId >= 0 && !known.test(itemId))
		{
			warnings.add("icon.itemId " + itemId + " isn't an item in the game, left out");
			itemId = -1;
		}
		if (kind != Kind.ICONS)
		{
			return;
		}
		int kept = 0;
		for (int i = 0; i < icons.length; i++)
		{
			if (!known.test(icons[i]))
			{
				warnings.add("progress item " + icons[i] + " isn't an item in the game, left out");
				continue;
			}
			icons[kept] = icons[i];
			litBefore[kept] = litBefore[i];
			litAfter[kept] = litAfter[i];
			kept++;
		}
		icons = Arrays.copyOf(icons, kept);
		litBefore = Arrays.copyOf(litBefore, kept);
		litAfter = Arrays.copyOf(litAfter, kept);
		need = Math.min(need, kept);
		if (kept == 0)
		{
			kind = Kind.NONE;
		}
	}

	/**
	 * Gson's message for broken JSON, without the exception's class name or its link to the troubleshooting guide.
	 */
	private static String jsonError(JsonParseException e)
	{
		String message = e.getCause() != null && e.getCause().getMessage() != null ? e.getCause().getMessage()
			: e.getMessage();
		if (message == null)
		{
			return "unreadable";
		}
		int newline = message.indexOf('\n');
		if (newline >= 0)
		{
			message = message.substring(0, newline);
		}
		int colon = message.indexOf("Exception: ");
		return colon >= 0 ? message.substring(colon + "Exception: ".length()) : message;
	}

	static String cut(String s, int max)
	{
		return s.length() <= max ? s : s.substring(0, max - 3).trim() + "...";
	}

	private static final class Text
	{
		final String text;
		final Color color;

		Text(String text, Color color)
		{
			this.text = text;
			this.color = color;
		}
	}

	/**
	 * Reads fields of the expected type, noting anything it has to leave out.
	 */
	private static final class Reader
	{
		private final String where;
		private final List<String> warnings;

		Reader(String where, List<String> warnings)
		{
			this.where = where;
			this.warnings = warnings;
		}

		void warn(String warning)
		{
			warnings.add(where + warning);
		}

		/**
		 * The title: {"text": ..., "accent": "#rrggbb"}, where the accent is optional. The accent colours the title
		 * and the glow behind the item.
		 */
		Text title(JsonObject o)
		{
			JsonElement e = o.get("title");
			if (e == null || e.isJsonNull())
			{
				return null;
			}
			JsonObject title = e.isJsonObject() ? e.getAsJsonObject() : null;
			if (title == null || !title.has("text") || !title.get("text").isJsonPrimitive())
			{
				warn("\"title\" should be {\"text\", \"accent\"}, left out");
				return null;
			}
			return clean("title", title.get("text").getAsString(), color(title, "accent", "title.accent"));
		}

		/**
		 * A text slot: a string, or {"text": ..., "color": "#rrggbb"}. Numbers are taken as their text.
		 */
		Text text(JsonObject o, String field)
		{
			JsonElement e = o.get(field);
			if (e == null || e.isJsonNull())
			{
				return null;
			}
			String text;
			Color color = null;
			if (e.isJsonPrimitive())
			{
				text = e.getAsString();
			}
			else if (e.isJsonObject() && e.getAsJsonObject().has("text")
				&& e.getAsJsonObject().get("text").isJsonPrimitive())
			{
				text = e.getAsJsonObject().get("text").getAsString();
				color = color(e.getAsJsonObject(), "color", field + ".color");
			}
			else
			{
				warn("\"" + field + "\" should be a string or {\"text\", \"color\"}, left out");
				return null;
			}
			return clean(field, text, color);
		}

		/**
		 * Text on one line, cut short when it's too long. Null when there's nothing left.
		 */
		private Text clean(String field, String text, Color color)
		{
			text = text.replaceAll("\\s+", " ").trim();
			if (text.isEmpty())
			{
				return null;
			}
			if (text.length() > MAX_TEXT)
			{
				warn("\"" + field + "\" is over " + MAX_TEXT + " characters, cut short");
				text = cut(text, MAX_TEXT);
			}
			return new Text(text, color);
		}

		String string(JsonObject o, String field, int max)
		{
			JsonElement e = o.get(field);
			if (e == null || e.isJsonNull())
			{
				return null;
			}
			if (!e.isJsonPrimitive())
			{
				warn("\"" + field + "\" should be a string, left out");
				return null;
			}
			String s = e.getAsString().trim();
			return s.isEmpty() ? null : s.length() > max ? s.substring(0, max) : s;
		}

		Color color(JsonObject o, String field, String name)
		{
			String s = string(o, field, 20);
			if (s == null)
			{
				return null;
			}
			if (!HEX_COLOR.matcher(s).matches())
			{
				warn(name + " \"" + s + "\" isn't #rrggbb, default colour used");
				return null;
			}
			return new Color(Integer.parseInt(s.substring(1), 16));
		}

		Double number(JsonObject o, String field, String name)
		{
			JsonElement e = o.get(field);
			if (e == null || e.isJsonNull())
			{
				return null;
			}
			if (!e.isJsonPrimitive() || !((JsonPrimitive) e).isNumber())
			{
				warn(name + " should be a number");
				return null;
			}
			double d = e.getAsDouble();
			if (Double.isNaN(d) || Double.isInfinite(d))
			{
				warn(name + " should be a number");
				return null;
			}
			return d;
		}

		Integer integer(JsonObject o, String field, String name)
		{
			Double d = number(o, field, name);
			if (d == null)
			{
				return null;
			}
			if (d != Math.rint(d) || Math.abs(d) > Integer.MAX_VALUE)
			{
				warn(name + " should be a whole number");
				return null;
			}
			return d.intValue();
		}

		JsonObject object(JsonObject o, String field)
		{
			JsonElement e = o.get(field);
			if (e == null || e.isJsonNull())
			{
				return null;
			}
			if (!e.isJsonObject())
			{
				warn("\"" + field + "\" should be an object, left out");
				return null;
			}
			return e.getAsJsonObject();
		}

		JsonArray array(JsonObject o, String field)
		{
			JsonElement e = o.get(field);
			if (e == null || e.isJsonNull())
			{
				return null;
			}
			if (!e.isJsonArray())
			{
				warn("\"" + field + "\" should be an array, left out");
				return null;
			}
			return e.getAsJsonArray();
		}
	}
}
