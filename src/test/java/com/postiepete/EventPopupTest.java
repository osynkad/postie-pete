package com.postiepete;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class EventPopupTest
{
	private final Gson gson = new Gson();

	private EventPopup.Parsed paste(String json)
	{
		return EventPopup.fromPaste(gson, json.replace('`', '"'));
	}

	private EventPopup.Parsed response(String json)
	{
		return EventPopup.fromResponse(gson, json.replace('`', '"'));
	}

	@Test
	public void readsPopupsFromAResponse()
	{
		EventPopup.Parsed parsed = response("{`id`: `abc`, `data`: {}, `popups`: [{`title`: {`text`: `A`}}, {`main`: `B`}]}");
		assertEquals(2, parsed.popups.size());
		assertEquals("A", parsed.popups.get(0).title);
		assertEquals("B", parsed.popups.get(1).main);
		assertTrue(parsed.warnings.isEmpty());
	}

	@Test
	public void aResponseWithoutPopupsHasNone()
	{
		assertTrue(response("{`id`: `abc`, `data`: {`type`: `loot`}}").popups.isEmpty());
		assertTrue(response("{`error`: `outdated_plugin`}").popups.isEmpty());
		assertTrue(response("not json").popups.isEmpty());
		assertTrue(response("").popups.isEmpty());
	}

	@Test
	public void aResponseIsOnlyReadThroughItsPopupsArray()
	{
		// A server that happens to answer with a title shouldn't put it on screen
		assertTrue(response("{`title`: {`text`: `Hello`}, `main`: `World`}").popups.isEmpty());
		assertTrue(response("[{`title`: {`text`: `Hello`}}]").popups.isEmpty());
	}

	@Test
	public void aPasteCanBeOnePopupAnArrayOrAResponse()
	{
		assertEquals(1, paste("{`title`: {`text`: `A`}}").popups.size());
		assertEquals(2, paste("[{`title`: {`text`: `A`}}, {`title`: {`text`: `B`}}]").popups.size());
		assertEquals(1, paste("{`id`: `x`, `popups`: [{`title`: {`text`: `A`}}]}").popups.size());
	}

	@Test
	public void everythingButTitleOrMainIsOptional()
	{
		EventPopup.Parsed parsed = paste("{`title`: {`text`: `Only a title`}}");
		assertTrue(parsed.warnings.isEmpty());
		EventPopup p = parsed.popups.get(0);
		assertEquals("", p.main);
		assertEquals("", p.detail);
		assertEquals("", p.delta);
		assertEquals("", p.meta);
		assertEquals(-1, p.itemId);
		assertEquals(EventPopup.Kind.NONE, p.kind);
		assertFalse(p.complete);
	}

	@Test
	public void aPopupWithNeitherTitleNorMainIsSkipped()
	{
		EventPopup.Parsed parsed = paste("[{`detail`: `x`}, {`main`: `kept`}]");
		assertEquals(1, parsed.popups.size());
		assertEquals("kept", parsed.popups.get(0).main);
		assertEquals("popup 1: has neither \"title\" nor \"main\", skipped", parsed.warnings.get(0));
	}

	@Test
	public void textIsAStringOrTextWithAColour()
	{
		EventPopup p = paste("{`title`: {`text`: `T`}, `main`: {`text`: `M`, `color`: `#112233`}, `delta`: `+5`}").popups.get(0);
		assertEquals("M", p.main);
		assertEquals(new Color(0x112233), p.mainColor);
		assertEquals("+5", p.delta);
		assertEquals(EventPopup.GREEN, p.deltaColor);
	}

	@Test
	public void theTitleHasTextAndAnOptionalAccent()
	{
		EventPopup p = paste("{`title`: {`text`: `T`, `accent`: `#46d36e`}}").popups.get(0);
		assertEquals("T", p.title);
		assertEquals(new Color(0x46d36e), p.accent);

		p = paste("{`title`: {`text`: `T`}}").popups.get(0);
		assertEquals(EventPopup.ORANGE, p.accent);
	}

	@Test
	public void aTitleThatIsNotAnObjectIsLeftOut()
	{
		EventPopup.Parsed parsed = paste("{`title`: `T`, `main`: `M`}");
		assertEquals("", parsed.popups.get(0).title);
		assertEquals("\"title\" should be {\"text\", \"accent\"}, left out", parsed.warnings.get(0));

		parsed = paste("{`title`: {`accent`: `#46d36e`}}");
		assertTrue(parsed.popups.isEmpty());
	}

	@Test
	public void aBadColourFallsBackToTheDefault()
	{
		EventPopup.Parsed parsed = paste("{`title`: {`text`: `T`, `accent`: `orange`}}");
		assertEquals(EventPopup.ORANGE, parsed.popups.get(0).accent);
		assertEquals("title.accent \"orange\" isn't #rrggbb, default colour used", parsed.warnings.get(0));
	}

	@Test
	public void longTextIsCutShort()
	{
		String title = "This title is far too long to fit in a popup at all";
		EventPopup.Parsed parsed = paste("{`title`: {`text`: `" + title + "`}}");
		String cut = parsed.popups.get(0).title;
		assertTrue(cut, cut.length() <= EventPopup.MAX_TEXT);
		assertEquals("This title is far too long to fit in...", cut);
		assertEquals(1, parsed.warnings.size());
	}

	@Test
	public void onlyTheFirstFewPopupsAreShown()
	{
		EventPopup.Parsed parsed = paste("[{`title`: {`text`: `1`}}, {`title`: {`text`: `2`}}, {`title`: {`text`: `3`}}, {`title`: {`text`: `4`}}, {`title`: {`text`: `5`}}]");
		assertEquals(EventPopup.MAX_POPUPS, parsed.popups.size());
		assertEquals("only the first 3 popups are shown, 2 left out", parsed.warnings.get(0));
	}

	@Test
	public void brokenJsonSaysWhere()
	{
		EventPopup.Parsed parsed = paste("{`title`: {`text`: `T`},\n`main`: }");
		assertTrue(parsed.popups.isEmpty());
		assertTrue(parsed.warnings.get(0), parsed.warnings.get(0).startsWith("not valid JSON: "));
		assertTrue(parsed.warnings.get(0), parsed.warnings.get(0).contains("line 2"));
	}

	@Test
	public void anEmptyPasteSaysSo()
	{
		assertEquals("the payload is empty", paste("  ").warnings.get(0));
	}

	@Test
	public void theIconIsOptionalAndItsQuantityDefaultsToOne()
	{
		EventPopup p = paste("{`title`: {`text`: `T`}, `icon`: {`itemId`: 4151}}").popups.get(0);
		assertEquals(4151, p.itemId);
		assertEquals(1, p.itemQuantity);

		p = paste("{`title`: {`text`: `T`}, `icon`: {`itemId`: 995, `quantity`: 1000}}").popups.get(0);
		assertEquals(1000, p.itemQuantity);

		EventPopup.Parsed parsed = paste("{`title`: {`text`: `T`}, `icon`: {}}");
		assertEquals(-1, parsed.popups.get(0).itemId);
		assertEquals("\"icon\" has no \"itemId\", left out", parsed.warnings.get(0));
	}

	@Test
	public void anUnknownProgressTypeLeavesTheRestOfThePopup()
	{
		EventPopup.Parsed parsed = paste("{`title`: {`text`: `T`}, `main`: `M`, `progress`: {`type`: `pie`, `slices`: 3}}");
		EventPopup p = parsed.popups.get(0);
		assertEquals(EventPopup.Kind.NONE, p.kind);
		assertEquals("M", p.main);
		assertEquals("progress type \"pie\" isn't known, left out", parsed.warnings.get(0));
	}

	@Test
	public void readsABar()
	{
		EventPopup p = paste("{`title`: {`text`: `T`}, `progress`: {`type`: `bar`, `from`: 0.74, `to`: 1.25, `of`: 1,"
			+ " `label`: `125%`}}").popups.get(0);
		assertEquals(EventPopup.Kind.BAR, p.kind);
		assertEquals(0.74, p.from, 0);
		assertEquals(1.25, p.to, 0);
		assertEquals(1, p.of, 0);
		assertEquals("125%", p.label);
		// A bar past its goal isn't done until the endpoint says so
		assertFalse(ToastOverlay.isComplete(p));
	}

	@Test
	public void readsSegments()
	{
		EventPopup p = paste("{`title`: {`text`: `T`}, `progress`: {`type`: `segments`, `from`: 2, `to`: 3, `of`: 4}}")
			.popups.get(0);
		assertEquals(EventPopup.Kind.SEGMENTS, p.kind);
		assertEquals(2, p.from, 0);
		assertEquals(3, p.to, 0);
		assertEquals(4, p.of, 0);
		assertNull(p.label);
	}

	@Test
	public void manySegmentsAreDrawnAsABar()
	{
		EventPopup.Parsed parsed = paste("{`title`: {`text`: `T`}, `progress`: {`type`: `segments`, `to`: 30, `of`: 50}}");
		assertEquals(EventPopup.Kind.BAR, parsed.popups.get(0).kind);
		assertEquals(30, parsed.popups.get(0).from, 0);
		assertEquals(1, parsed.warnings.size());
	}

	@Test
	public void readsItemStates()
	{
		EventPopup p = paste("{`title`: {`text`: `T`}, `progress`: {`type`: `items`, `need`: 3, `items`: ["
			+ "{`itemId`: 1, `state`: `had`}, {`itemId`: 2, `state`: `new`}, {`itemId`: 3}]}}").popups.get(0);
		assertEquals(EventPopup.Kind.ICONS, p.kind);
		assertEquals(3, p.need);
		assertTrue(p.litBefore[0] && p.litAfter[0]);
		assertTrue(!p.litBefore[1] && p.litAfter[1]);
		assertTrue(!p.litBefore[2] && !p.litAfter[2]);
	}

	@Test
	public void dropsItemsTheGameDoesNotHave()
	{
		EventPopup p = paste("{`title`: {`text`: `T`}, `icon`: {`itemId`: 99999}, `progress`: {`type`: `items`, `items`: ["
			+ "{`itemId`: 1, `state`: `had`}, {`itemId`: 99998}]}}").popups.get(0);
		List<String> warnings = new ArrayList<>();
		p.dropUnknownItems(id -> id < 50000, warnings);
		assertEquals(-1, p.itemId);
		assertEquals(1, p.icons.length);
		assertEquals(1, p.need);
		assertEquals(2, warnings.size());
	}

	@Test
	public void readsARankAndATimer()
	{
		EventPopup rank = paste("{`title`: {`text`: `T`}, `progress`: {`type`: `rank`, `from`: `3rd`, `to`: `2nd`}}")
			.popups.get(0);
		assertEquals(EventPopup.Kind.RANK, rank.kind);
		assertEquals("2nd", rank.rankTo);

		EventPopup.Parsed timer = paste("{`title`: {`text`: `T`}, `meta`: `x2`, `progress`: {`type`: `timer`, `endsAt`: 5000}}");
		assertEquals(EventPopup.Kind.TIMER, timer.popups.get(0).kind);
		assertEquals(5000, timer.popups.get(0).endsAt);
		assertEquals(0, timer.popups.get(0).startedAt);
		// A timer's meta has the same muted colour as any other
		assertEquals(EventPopup.MUTED, timer.popups.get(0).metaColor);
	}

	@Test
	public void completeCanBeTrueOrCarryALine()
	{
		assertTrue(paste("{`title`: {`text`: `T`}, `complete`: true}").popups.get(0).complete);
		EventPopup p = paste("{`title`: {`text`: `T`}, `complete`: {`line`: `Team Elk is now 1st`}}").popups.get(0);
		assertTrue(p.complete);
		assertEquals("Team Elk is now 1st", p.completeLine);
	}

	@Test
	public void defaultTestPayloadParsesCleanly()
	{
		EventPopup.Parsed parsed = EventPopup.fromPaste(gson, PostiePeteConfig.TEST_PAYLOAD_DEFAULT);
		assertEquals(1, parsed.popups.size());
		assertTrue(parsed.warnings.toString(), parsed.warnings.isEmpty());
	}
}
