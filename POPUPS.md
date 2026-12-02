# Postie Pete: popup examples

When an event counts towards something, your API can answer with popups that the player sees in game. This page shows what you can build with them, with the payload behind each one.

## Your API decides what a popup says

Postie Pete doesn't know what a bingo, a goal or a clan hiscore is. A popup is a set of generic building blocks, and your API fills them in however it likes:

- a **title**, with your own accent colour, and short **meta** text beside it
- an item **icon**, with a stack quantity if you want one
- a **main** line, a **delta** at its right and a smaller **detail** line under it, each in any colour
- one **progress** row: a `bar`, `segments`, a row of `items`, a `rank` change or a live `timer`
- **complete**, which plays a celebration and swaps in a closing line

The plugin only draws what you send: the words, numbers, colours and what counts as progress are all up to you. The same few fields make every example below, from bingo tiles to news the player missed while offline.

There are some limits so a popup always fits on screen: one progress row, item icons only, text cut short after 40 characters and up to 20 items or segments in a row. Anything you leave out isn't drawn and the popup closes up around it. The player picks the style (toast or medallion), the frame and how big the celebration is; your payload stays the same.

Each payload below is a single popup. Send it in a `popups` array in your API's response to an event. The full field reference is in [DEVELOPMENT.md](DEVELOPMENT.md#popups), along with how to paste a payload into the plugin settings and see it in game.

The GIFs show the default look: the toast style with the game's own frame.

- [Only a title and main line](#only-a-title-and-main-line)
- [Bingo: item for a tile](#bingo-item-for-a-tile)
- [Bingo: any 3 of a set](#bingo-any-3-of-a-set)
- [Bingo: item quantity](#bingo-item-quantity)
- [News while away](#news-while-away)
- [Personal goal: 75% of the way](#personal-goal-75-of-the-way)
- [Power hour](#power-hour)
- [Leaderboard: new PB kill time](#leaderboard-new-pb-kill-time)
- [Clan hiscore overtake](#clan-hiscore-overtake)

## Only a title and main line

The smallest popup worth sending. With no icon the text starts at the left edge, and with no progress the popup is only as tall as its two lines.

![A popup with only a title and a main line](docs/popups/minimal.gif)

```json
{
  "title": { "text": "Postie Pete" },
  "main": "Only a title and a main line"
}
```

## Bingo: item for a tile

A drop that counts towards a bingo tile of three pieces. One piece was already in, so the segments go from 1 to 2 of 3 and the new segment fills in brighter than the old one. The `key` makes a newer popup for the same tile replace this one instead of queueing behind it.

![A bingo popup for a Bandos tassets drop filling the second of three segments](docs/popups/bingo-item.gif)

```json
{
  "key": "bingo:winter:tile-14",
  "title": { "text": "Winter Bingo" },
  "meta": "Team Elk",
  "icon": { "itemId": 11834 },
  "main": "Bandos tassets",
  "delta": "+5 pts",
  "detail": "Tile 14 - Bandos armour piece",
  "progress": { "type": "segments", "from": 1, "to": 2, "of": 3 }
}
```

## Bingo: any 3 of a set

A tile that takes any 3 items from a set. Each item is `had`, `new` or missing, and the obtained ones come first. The plugin works out the `2/3` and the `1 to go` from the items, so this payload has no `delta`. The detail has its own muted colour.

![A bingo popup for a Torva platebody with a row of five Nex items, two of them obtained](docs/popups/bingo-any-of.gif)

```json
{
  "key": "bingo:winter:tile-9",
  "title": { "text": "Winter Bingo" },
  "meta": "Team Elk",
  "icon": { "itemId": 26384 },
  "main": "Torva platebody",
  "detail": { "text": "Tile 9 - Any 3 Nex uniques", "color": "#b8aa8e" },
  "progress": {
    "type": "items",
    "need": 3,
    "items": [
      { "itemId": 26382, "state": "had" },
      { "itemId": 26384, "state": "new" },
      { "itemId": 26386 },
      { "itemId": 26372 },
      { "itemId": 26235 }
    ]
  }
}
```

## Bingo: item quantity

A tile for a total amount of an item. The icon's `quantity` picks the game's own stack picture and prints the count on it, and the bar fills from the old total to the new one.

![A bingo popup for 480 Zulrah's scales filling a bar towards 10,000](docs/popups/bingo-quantity.gif)

```json
{
  "key": "bingo:winter:tile-3",
  "title": { "text": "Winter Bingo" },
  "meta": "Team Elk",
  "icon": { "itemId": 12934, "quantity": 480 },
  "main": "Zulrah's scales x480",
  "delta": "+480",
  "detail": "Tile 3 - 10,000 Zulrah's scales",
  "progress": { "type": "bar", "from": 6940, "to": 7420, "of": 10000 }
}
```

## News while away

A popup doesn't have to be about the event that triggered it. Here the API adds news the player missed to its response to their next event. There's no icon, the title has a blue accent and the delta is red because the team lost a place. The bar has no `from`, so nothing new fills, and its `label` replaces the count.

![A popup saying Team Wolf took 1st while the player was away](docs/popups/news-while-away.gif)

```json
{
  "key": "news:bingo:lead",
  "title": { "text": "While you were away", "accent": "#5fb8ff" },
  "meta": "Winter Bingo",
  "main": "Team Wolf took 1st",
  "delta": { "text": "-1 place", "color": "#ff3a2a" },
  "detail": { "text": "Wolf finished tile 22 at 21:14", "color": "#b8aa8e" },
  "progress": { "type": "bar", "to": 186, "of": 190, "label": "4 pts to retake 1st" }
}
```

## Personal goal: 75% of the way

A goal the player set themselves: here, how far they are through the kills it takes on average to get a Tanzanite fang. The segments have a `label`, so the row says `75%` in place of `3/4`.

![A goal popup for a Tanzanite fang filling the third of four segments](docs/popups/goal.gif)

```json
{
  "key": "goal:43",
  "title": { "text": "Goal" },
  "icon": { "itemId": 12922 },
  "main": "Tanzanite fang",
  "detail": { "text": "75% of an average drop", "color": "#b8aa8e" },
  "progress": { "type": "segments", "from": 2, "to": 3, "of": 4, "label": "75%" }
}
```

## Power hour

A clan event with a time limit. The `timer` bar drains from `startedAt` to `endsAt` (epoch milliseconds), turning from green to yellow to red, and the time left counts down live. The meta names the boss and the detail shows the player's own points. The GIF shows it with 23:41 left.

![A Power Hour popup for a Twisted bow with a timer bar counting down](docs/popups/power-hour.gif)

```json
{
  "title": { "text": "Power Hour", "accent": "#ffff00" },
  "meta": "Chambers of Xeric",
  "icon": { "itemId": 20997 },
  "main": "Twisted bow",
  "delta": "+20 pts",
  "detail": { "text": "You: 64 pts", "color": "#b8aa8e" },
  "progress": { "type": "timer", "startedAt": 1796160458321, "endsAt": 1796164058321 }
}
```

## Leaderboard: new PB kill time

The API compares a kill's time with its own leaderboard and answers when the player moves up. The delta is the time saved, and the `rank` row slides the old place out and the new one in, with the gap to the next place as `sub`.

![A New PB popup for a Zulrah kill time moving the player from 5th to 3rd](docs/popups/pb-kill-time.gif)

```json
{
  "key": "pb:zulrah",
  "title": { "text": "New PB", "accent": "#ffb83f" },
  "meta": "Zulrah",
  "icon": { "itemId": 12921 },
  "main": "Kill time 0:58.2",
  "delta": "-3.6s",
  "detail": { "text": "Old PB 1:01.8", "color": "#b8aa8e" },
  "progress": { "type": "rank", "from": "5th", "to": "3rd", "sub": "1.4s to 2nd" }
}
```

## Clan hiscore overtake

A kill moves the player past a clanmate on a clan hiscore. The main line names who they passed, and the `key` keeps one popup per board, so a quick run of kills updates it instead of stacking up.

![A Clan Hiscores popup saying the player passed Smattran on Nex kill count](docs/popups/hiscore-overtake.gif)

```json
{
  "key": "hiscore:nex-kc",
  "title": { "text": "Clan Hiscores" },
  "meta": "Nex KC",
  "icon": { "itemId": 26382 },
  "main": "You passed Smattran",
  "delta": "+1 kc",
  "detail": { "text": "Your Nex KC: 312", "color": "#b8aa8e" },
  "progress": { "type": "rank", "from": "6th", "to": "5th", "sub": "9 kc to 4th" }
}
```
