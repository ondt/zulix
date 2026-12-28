# Colors

Zulix has one palette: 38 colors for each theme, and one see-through neutral in three strengths. They're neutrals with a
trace of violet, one violet in a few strengths, and a few other hues with a fixed meaning. The hues are from the same family
as the colors Zulip gives channels: medium light, a little soft, warm.

- `ui/theme/Palette.kt` has the values, by name, for dark and light. No other file has a color of its own.
- `ui/theme/ColorRoles.kt` fills Material's roles from it.
- `ui/theme/ZulixColors.kt` has what Material has no role for, by what it's for.

Screens take colors from the last two, `MaterialTheme.colorScheme` and `ZulixTheme.colors`, never from the palette itself.
The values are in OKLCH steps, so change one only together with its neighbors.

## The palette

| Name | For |
|---|---|
| page | what everything lies on: top bar, tab bar, muted rows, gaps in a feed, the splash screen |
| row | rows and messages |
| sheet | bottom sheets, and on light also menus |
| raised | what's on a sheet, dialogs, pickers, a field at rest on dark |
| raisedMore | one step further: fields in dialogs, buttons that are off, floating notes, suggestions, menus on dark |
| unread, unreadMore | a row with something unread, and a shape on it |
| unreadMark | what's new: the @, the time, the strip beside a message, the dot of another organization, counters on tabs |
| unreadFill | behind the number of unread messages |
| line | thin lines: dividers, quotes, tables, spoilers |
| outline | edges that matter, and neutral marks: offline, bots, boxes to tick |
| mutedText, mutedIcon | what's muted, without any hue |
| strongText, text, quietText | names and titles; the first level; the second level, also for icons |
| violet | the accent as text, a mark or a small fill: filled buttons, text buttons, switches, progress, the cursor |
| violetFill | the floating button, the one chosen among others, and pills in fields |
| violetSoft | what's on, and the pill of a person's name |
| onViolet, onVioletFill | on violet; on violetFill and violetSoft |
| violetTint | a message that mentions you |
| pulse | violet at 20 percent, over what a link or the like led to, for a moment |
| red, redTint | what deletes or has failed, and behind it |
| amber, amberMark, amberTint | a warning; idle; behind warnings and found words |
| star | starred messages |
| green, greenMark, greenTint | what was added; active; behind what was added |
| teal, tealTint, tealFill | groups and votes; a message that mentions a group; a group's pill and your vote |
| blue | links in messages, and in topic names where those are links (topic bars and a topic's top bar) |
| chartBlue, chartYellow, chartRed | lines and bars in charts: everyone or all people, bots, you. Apart also for the color-blind, and never for text |
| faint, soft, strong | text at 5, 7 and 14 percent, for shapes in messages: large ones, small ones, your own reaction |

## Material's roles

| Role | Color |
|---|---|
| `surface`, `background`, `surfaceContainerLowest` | page |
| `surfaceContainerLow` | sheet |
| `surfaceContainer` | row |
| `surfaceContainerHigh` | raised |
| `surfaceContainerHighest` | raisedMore |
| `surfaceBright` | raisedMore on dark, row on light |
| `onSurface`, `onSurfaceVariant` | text, quietText |
| `outline`, `outlineVariant` | outline, line |
| `primary`, `secondary`, `tertiary` | violet |
| `primaryContainer`, `tertiaryContainer` | violetFill |
| `secondaryContainer` | violetSoft |
| `error`, `errorContainer` | red, redTint |

A few of Material's components need another role than their own: the tab bar is `surface`, the top bar while choosing rows is
`surfaceContainer`, so that it stands out, rows in groups are
`surfaceContainer`, or `surfaceContainerHigh` on a sheet, menus on dark are `surfaceBright`, and fields go through
`pillFieldColor` and `formFieldColors`.

## Rules

1. Take a surface by its place: the page, a row on it, a sheet over it, something raised on those. A field in use is brighter
   than at rest.
2. On light, raised and row are both white. What lies on a white row is raisedMore.
3. Every filled button is violet with onViolet, Material's own colors for it, and there's one for the main action of each part of
   the screen. violetFill has less than the 3:1 that a button needs beside other things. The floating button keeps violetFill, as it
   stands alone.
4. One violetFill in each part of the screen: the floating button, or the one that's chosen. Other things that are on are
   violetSoft, except buttons in a field that are on, where violetSoft could hardly be seen: they are violetFill too.
   The names below a chart that are on are neutral (`chartLegend`), as the lines' colors clash with violet. On light that's page
   rather than raisedMore, on which chartYellow has less than 3:1.
5. On violetFill everything is onVioletFill, also errors, progress and edges. Say what's wrong with an icon there, as red is
   hard to read on it.
6. Violet is for what can be pressed or is on. What's new is unreadMark.
7. Red, amber, green, teal and blue only with their meaning, and always with a word, an icon or a shape that says the same. For
   decoration take a neutral.
8. mutedText and mutedIcon are only for what someone has muted. Text that's merely less important is quietText.
9. The steps between a page, rows, sheets and cards are small on purpose, about 1.1:1 to 1.2:1. They're everywhere, and strong
   ones would be loud.
10. A new meaning may get a new color. A new shade of one that's there may not.

Text has at least 4.5:1 on every surface it can be on, and marks and icons 3:1. These have less, on purpose, and only on
light: channel icons and the star, which turn brown when they're darker, and the bars of the storage page. Each of them has
its name or a shape of its own beside it.

## Colors from elsewhere

- Channel icons have the colors people chose. On dark they stay as they are, unless they'd be too dark to see. On light they're a
  little darker and stronger (`lightIcon` in `ZulixColors.kt`), but never lighter: dark ones stay as they
  are. Take them only from `channelIcon` and `channelIconOn`.
- The storage page takes the colors of its five largest parts from the channel colors, unchanged.
- What's on a picture or video is black and white in both themes (`OnPicture`).
- A veil over a screen is always `Veil`, black at 32 percent.
- Formulas have the colors their author wrote.
- The app's icons and the splash screen are Android resources (`res/values/colors.xml`), which can't read the palette. The
  splash screen's background has to be the same as page.
- Masks for fading something out are black, but no black is drawn.

## Two choices in the settings

`FeedLook` (the backgrounds in feeds) and `CounterLook` (unread numbers) each choose among palette colors. In the look with
lighter bars, messages on light are page and not row, as nothing is lighter than white.

Unread numbers, with their @ and time, are by default one step from what they're on: violet on rows with something unread,
gray elsewhere. In the other look they have unreadFill and unreadMark everywhere.
The counters on tabs are unreadMark in both looks, as they lie on gray icons.

Both choices are temporary, and the one that stays goes into `ZulixColors`.
