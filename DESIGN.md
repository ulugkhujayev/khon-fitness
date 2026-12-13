# Khon Fitness design rules

These rules bind the mockup and the Kotlin app. A screen that breaks one
of them is a defect. Since 2026-09-12 the rules follow Apple's Human
Interface Guidelines (Typography, Color, Dark Mode, Layout, Lists,
Toolbars, Tab bars, Buttons, Sheets, Materials) as closely as Android 9
allows. Owner feedback that produced the earlier rules, 2026-09-08:
floating x icons, misaligned name fields, captions on every field, huge
padded cards, per-item buttons, "Updated" lines.

## HIG mapping

- Typeface: Inter, bundled, as the stand-in for SF Pro. Weights Regular,
  Medium, Semibold, Bold only; no Light. The interval timer is the one
  exception: it uses IBM Plex Sans Bold, bundled with its OFL license in
  `docs/IBM-PLEX-SANS-LICENSE.txt`.
- Text styles at the default size: Large Title 34/41 bold, Title 1 28/34
  bold, Title 2 22/28 bold, Headline 17/22 semibold, Body 17/22, Subheadline
  15/20, Footnote 13/18, Caption 1 12/16, Caption 2 11/13. Tabular figures
  for numbers.
- Dark appearance semantic colors: background #000000, group surface
  #1C1C1E, fill inside a group #2C2C2E, separator #38383A, label white,
  secondary label and placeholders #AEAEB2 (Apple's increased-contrast
  gray), tertiary #636366 for chevrons, the grabber, dots and off controls
  only, never for text. Accent systemOrange #FF9F0A, green #30D158, blue
  #0A84FF, red #FF6961 (increased contrast). Text and symbols on an
  accent, green or red fill are black.
- Contrast: every text color on every fill it sits on reads at 4.5:1 or
  more (3:1 for 18 sp bold and up, and for symbols), placeholders
  included, the stretch player's phase fill and the interval timer's
  black too.
  `TextPairs` in `Theme.kt` lists the pairs and `ContrastTest` checks
  them; it also fails a raw color (hex, or white or black at an alpha)
  for text in the screens, so every such color is a token in `K`. Off
  controls are exempt.
- Navigation bar: 56 pt, a round 36 pt Back button with a chevron and no
  text on a 48 pt target (the same round button sits in a tab's large
  title, reaching 2 pt past its 44 pt row), the title centered in Headline between two equal 88 pt sides, the
  primary action trailing as a 34 pt accent capsule ("Done") or a round
  symbol button ("+"). A hairline fades in on its bottom edge over the
  first 16 pt of scroll. A capsule that is off (the cardio form's Save
  without a time or distance) is #2C2C2E with muted text.
- Large title: 34 bold on the leading edge at the top of a tab screen;
  bar items trailing as round symbol buttons. It stays at the top and
  folds as the content scrolls: over the first 12 pt the bar's bottom edge
  rises with the content (60 pt to 48), over the first 40 pt the title
  shrinks toward its leading edge to about 20 pt, and a hairline fades in
  once content passes under it. At a large font scale the title row grows
  to the title's line height and the fold distance stays 12 pt. History's
  title row is the one exception: it does not fold (see History).
- Tab bar: a floating capsule 60 pt tall, 24 pt from the sides, 10 pt above
  the bottom edge, group surface with a 1 pt hairline and a soft shadow;
  three items with filled symbols and 11 pt labels; the selected item sits
  on a #2C2C2E capsule tinted accent. The capsule slides to the tab tapped
  on a quick spring (damping 20, stiffness 240, mass 0.8) with a light
  haptic click, and the screens shift 50 pt sideways and fade over 150 ms
  as they swap. Segmented controls slide and click the same way. A
  screen pushed from a tab belongs to that tab: the bar marks the tab
  under it on the back stack (an exercise opened from History marks
  History).
- Inset grouped lists: radius 20 pt, rows 48 pt minimum with 17 pt Body,
  hairline separators inset to the text, values in secondary label on the
  right, a small chevron symbol in tertiary label. Section headers are
  Footnote in secondary label, sentence case, inset 16 pt. Field labels in
  editors are Body in label color, values on the right.
- Buttons: one prominent button per screen, a 50 pt full-width capsule in
  accent with black 17 semibold text. Other actions are plain accent text,
  tinted capsules or action rows (see Buttons and Editors). Destructive is
  red.
- Sheets: top radius 24, a 36x5 grabber in tertiary label, the sheet on
  #1C1C1E, groups inside on the elevated #2C2C2E. Swipe to dismiss.
- Toggles: 51x31 with systemGreen on, #3A3A3C off, white thumb.
- Materials: Android 9 has no live blur, so bars are opaque group surface
  instead of Liquid Glass. Content does not show through them.
- Minimum tap target 44x44. Screen margin 16. Rhythm 8.

## Grid

- 4 px base. Horizontal screen padding 16 px. Vertical rhythm 8 px.
- One column. Nothing floats. Every element sits on the left edge, the
  right edge, or in a fixed-width column.
- Frame 390 px wide. No horizontal scroll ever.

## Type

- One family: system sans (Roboto on Android, -apple-system in the
  mockup). Numbers use tabular figures (font-variant-numeric: tabular-nums).
- Sizes come from the HIG mapping above. Nothing else.
- No uppercase tracking labels. No captions above inputs.

## Color

- Values come from the HIG mapping above. Modality colors come from the
  modality list.
- A color is shown as a 12 px filled circle. A color is edited on a
  full-screen editor with a row of 12 preset circles; tap one. No
  native color input.
- Import: the source on a card (a red heart tile, "Health Connect",
  "Last 60 days"); then "3 new sessions from the band" over two-line
  rows: a runner tile in the exercise's color, the workout type with the
  exercise it imports as on the right of the same line (Choose in
  accent), and "Mon, Oct 5 · 32 min · 5.2 km · 141 bpm · Mi Fitness"
  (the app that wrote it) on a line of its own; a footnote; "Import 1
  session" or "Import all 3 sessions" ("Import 2 matched" when some need
  a pick). Reading, all caught up, and missing
  access are each a card with a symbol, a title and a line, with the one
  action. Debug builds add a "Debug: write a test run" text button.

## Lists

- A list is a grouped inset list, iOS Settings style: one rounded
  surface (#1a1a1d, radius 14) that holds 54 px rows separated by inset
  hairlines. No card per item, no outer border, no shadow.
- Row anatomy, left to right: optional 12 px color dot (24 px column),
  primary text, spacer, optional secondary text or value in muted color,
  optional chevron "›" in muted color (24 px column). All vertically
  centered on one baseline.
- Tap the row to open its editor. No buttons inside rows. No x, no
  Open, no Use, no Edit. Destructive and secondary actions live in the
  editor screen, at the bottom, as action rows (see Editors).
- Add on a list screen is a round "+" in the bar. Inside an editor it is
  a full-width 48 px tinted "Add …" button 12 px under its list (Add
  block, Add exercise, Add second exercise, Add stretch). A program's blocks are
  numbered like a session's: the index in a 24 px accent-tinted circle.
  A routine's order rows carry up, down and remove as bare symbols on
  48 px targets (remove in red; up off on the first row, down on the last).
- No dates on list rows unless the row IS a date (history).
- Rows that open a part of the app lead with a 30 px icon tile like iOS
  Settings: a 17 px symbol on a rounded square (radius 7) of its color,
  black or white, whichever reads better (`inkOn`): black on orange,
  green, blue and the cardio type colors, white on gray. The tile is decorative; the row names it. The Plan tab's
  Library holds Exercises and Stretches; Settings opens from the gear on
  Today. Settings rows carry tiles too.
- The Plan tab: the large title "Plan" with a round "+" (a 36 px circle
  on a 48 px target) that opens a sheet of four rows with tiles: Gym
  program, Cardio workout, Stretch routine, Exercise. Then This week with
  an accent "Edit" (48 px target) on its section title, over a strip of
  seven columns, Monday to Sunday, across the screen width with a 10 px
  inset on each side (no card), each 1/7 of the rest (48.6 px at 360)
  and a full tap target. Below 336 px each column is exactly 48 px and the
  strip scrolls sideways, with today in view at first. Each column holds
  the day's letter (M T W T F S S) in 12 px muted, under it a 40 px
  Surface2 circle with the day's symbol at 22 px. A gym program is a
  dumbbell in accent; a cardio workout by its type id, run a runner,
  bike a bike, swim a swimmer, any other or none a heart, in the type's
  own color (muted without a type); rest is a moon in RestSymbol
  (#8E8E93). Every symbol color reads at 3:1 or more on Surface2.
  Today's letter is accent and bold. A day a one-day change set keeps its
  5 px accent dot, under the circle. A tap selects a day (today at first;
  not saved). The selected day's circle gets a 2 px accent ring (3:1 on
  the page and on Surface2), and one line under the strip, 15 medium, names
  it in full ("Wed · Rest", "Thu · Norwegian 4×4"; long names wrap). The
  strip stays one row at every font scale. Each column is a tab with its
  selected state and speaks its day, full item name, "Today" and
  "Changed for this day only".
- Gym programs, cardio workouts and stretch routines are rows with the
  title over a muted line (up to two lines each), 56 px minimum: a dot
  (filled = active) for programs and routines, a type pill (11 px text in
  the type's color on Surface2, radius 9) for cardio workouts. Archived
  workouts follow under an "Archived" title. An empty list says "No …
  yet"; with no programs a "Create program" row in accent follows.
- The Exercises list: search, then strength exercises under muscle
  section titles in alphabetical order, then one "Archived (n)" row,
  closed at first, whose chevron turns down when a tap opens the archived
  exercises in muted text under it. No kind switch and no muscle filter.
- The week plan's section title sums up the template ("5 training days ·
  2 rest days", "1 training day" in the singular). Each weekday leads
  with a tile of what it holds in its color (a dumbbell for a program, a
  runner for cardio, a moon for rest), today's weekday name is in
  accent, and a footnote says a change applies from today on.
- A cardio workout's editor has a Type row alone in its group, with the
  footnote "Changes the color and type of past sessions too." (not on a
  new workout). Type opens a sheet of the live types with their colors
  and "New type…", which opens a sheet with Name, Color and Add type (off
  while the name is blank).
- Settings has four groups: Backup (export, import, restore a saved
  copy), Health ("Heart rate data" with a red heart tile, then "Maximum
  heart rate" with a red heart-square tile and its value on the right in
  15 tabular figures: white when typed, muted when measured, "Not set"
  muted without either), App (version,
  the APK updater's state, reopen after updates) and Reset to built-in
  data in red on its own. A footnote under Backup, App and Reset says
  what it holds or does; the backup footnote shows how the last export
  or import went, red on error.
- The compare screen (from the last group of Progress, a plain row with a
  chevron) has the nav bar "Compare", then a group of two rows, the left
  and the right period: the date range, the choice in muted text, a
  chevron. Each opens a sheet titled "Left column" or "Right column" with
  one choice list: six presets, the programs (name over a muted date
  range), and Custom dates, whose From and To date rows appear under it
  while it is checked. The facts follow as grouped lists under the
  History section titles (the first group has none). Each row holds the
  label, then two right-aligned value columns in tabular figures and the
  same color. Both columns are as wide as the widest value on the screen,
  at most 30 % of the row, so a long label wraps or ends in an ellipsis
  and never moves them; a set wraps before "×", a pace before its unit.
  When a value part does not fit that width (a large font on a narrow
  phone), every row puts the label on its own line over the two columns.
  A row speaks its label and each value with its period's range.
- Heart rate data: the editor bar with Back, then one grouped list of
  56 px rows: the session name 17 over the date 15 muted, the state on
  the right in 15 muted with tabular figures ("avg 128 · max 164",
  "Waiting for data", "No data", "Removed", "Not read", "No time range"),
  at most 136 px wide so the date keeps its line, and a chevron. A row
  speaks its name, date and state in words. Without Health Connect or
  its heart rate permission, the Import screen's card sits over the
  list ("Read heart rate" and Allow). A tap opens a sheet: the name as
  its title, the date in muted, then an elevated group of label/value
  rows (Time range "18:02 to 19:14", Readings "412 read · 398 used",
  First reading, Last reading, Longest gap "45 s", Round 1, Source, Also
  seen, Average, Maximum; "Heart rate" with the state when there is no
  filled read; "Workout" with start and finish for a gym session that can
  take its time range). Under it, 20 px down, action rows: "Use this time
  range" (a check) and "Read again" (a clock arrow) in accent, dim while
  they run, and "Remove" (a trash can) in red in a group of its own,
  which asks in a confirm sheet first. A failed "Read again" shows one
  muted footnote under the groups, "Health Connect did not answer". Any
  other result shows only in the rows.
- Empty state: one muted line, no illustration. Where a screen has nothing
  to show yet and an action fixes it, a card shows a 32 px symbol, a title
  in Headline, a muted 15 line and the action (iOS content-unavailable
  view).
- A search that finds nothing, on a screen or in a pick sheet, shows the
  no-results view in the list's card: a 32 px magnifying glass in muted,
  "No Results for “row”" in Headline, "Check the spelling or try a new
  search." in muted 15, centered.

## Editors

- Full screen, title at top, Back "‹" at left, Done at right.
- Fields are rows: label on the left in muted 14, value on the right in
  16. Text fields edit inline in the row. Selects open a bottom sheet
  with a checklist. Multi-select is a checklist too. A long pick list
  (exercises, stretches) has a search field over it, empty each time the
  sheet opens, that filters as you type.
- Fields sit in groups with section titles, so no label wraps (an
  exercise: name and kind; Muscles; Details). A muted footnote under a
  group says what its setting does, or why a value cannot change. A
  select that cannot change shows its value muted with a small lock
  instead of the chevron: an exercise's kind once a session, a program
  or the plan uses it.
- A toggle row gives its label all the width the switch leaves, and the
  whole row is the switch's target. The
  program's Active and the block's Superset have a footnote that says
  what they do. The active program's Active is fixed on; turning
  another program on moves the mark.
- A new type's color is picked in its sheet under a Color title: two rows
  of six 34 px circles on a card, the chosen one in a white ring 2.5 px
  wide with a 2 px gap, each on a 48 px target.
- Numbers use the number widget: minus button, value with unit suffix,
  plus button. No caption above it. No native spinner. A tap on − or +
  steps once with a light haptic click; held past 350 ms it repeats,
  160 ms apart and 15 ms faster each step down to 50, and saves once on
  release. The eating-window time steppers do the same. Steps and typed
  numbers stay inside the field's limits (effort 1 to 10, sets 1 to 10),
  so the field never shows a number that is not stored. An empty field
  with a numeric placeholder (last time, latest bodyweight) steps from
  that number, not from zero. Each − and + is a 48 x 48 dp tap
  target; the box is drawn 38 or 44 dp tall in the middle of that
  48 dp row, so the look stays slim. An editor field row is 176 dp wide at
  font scale 1.0 and grows with the font scale up to the room it has.
  At font scale 1.5 and up the field row stacks like a list row: the
  label on its own line, the widget under it at the end, full width.
  A value, unit or placeholder that still does not fit shrinks in steps
  down to 75 percent, then the paddings beside it narrow, and then it
  takes the size that fits, with no floor. Typical values keep their
  size; only extreme values get small. The unit stays and the value
  stays on one line.
- Bottom of the editor: actions as rows in grouped lists, like the
  actions at the end of an iOS contact: a 20 px symbol and the name in
  accent (Archive, Merge into…, Move up, Move down), the destructive one
  in red in a group of its own, both dim when off, the reason as a muted
  footnote under the groups, 32 px below the fields, groups 20 px apart.
- Every delete or remove asks first in a confirm sheet: what is deleted,
  a red full-width button, Cancel. Cancel changes nothing. That covers
  an exercise, a program, a block, an exercise taken out of a block, a
  stretch, a routine and a stretch taken out of a routine. Merge and
  Discard workout ask the same way, with counts in the line under the
  title ("3 checked sets are lost.").
- A merge has no Undo bar: the confirm sheet is the only step. A refused
  merge or delete shows its reason as the muted footnote under the
  editor's action groups.
- "Update the program too" refused: a sheet titled "Only this workout
  changed" with the reason in muted Body and an OK button. Screen readers
  hear the line when it shows.
- A new program or block is a draft. Nothing is saved, and there is no
  Delete, until Done saves the program or the first exercise saves the
  block. Add block on a new program saves it as Done would (the typed
  name or "New program", and its Active choice) so the block has a home.
  From then on it is a saved program: it shows Delete, and leaving
  without Done keeps it.
- A new routine is not a draft. "Stretch routine" under "+" on Plan saves it at once as
  "New routine", with no stretches, active only when it is the first
  routine, and opens it in its editor. "+" does nothing while that save
  runs, so a double tap makes one routine. The editor edits a saved
  routine: each edit writes at once, Done and Back leave, and leaving
  keeps the routine. The user deletes an unwanted one with Delete.
  The routine's Active has a footnote that says what it does;
  turning it off leaves no routine active.
- The stretch editor groups its fields: name and guide; Timing (Per
  side, Reps, Rep count, Hold or Time); Details (Muscles, Cue, Link);
  Watch the reference once there is a link. Delete is off with the reason
  as a footnote for a built-in stretch and for one a routine row uses
  ("In use by 2 routine rows."), counted once the stretch is on screen;
  a delete refused at confirm time keeps the editor open with the reason.
- The bar keeps its title centered and shows a hairline once content
  scrolls under it, fading in over the first 16 px.

## Buttons

- One primary button per screen at most: 50 px tall, full width, accent
  fill, black text. Start, Finish, Done.
- Every tap target is 48 x 48 px or more (`TapTargetTest` checks each
  tab): a smaller symbol or capsule sits in the middle of a 48 px target.
  A text field is 48 px tall; its width is what its steppers leave.
- All other actions are text buttons, 48 px tap height, no fill, no
  border. Exception: an action that must read as a button without
  competing with the primary one is a 48 px tinted capsule, its color as
  text on that color at 16 percent (accent; red for a destructive one).
  A session's Discard workout or Delete session is that capsule in red,
  full width at the end of the page.
- Icon buttons only in the top bar or the set-row check. Never floating
  inside a row.

## Set row (live session)

- Header: the 56 px navigation bar, Back, the program name in Headline,
  Finish as the trailing capsule; under it the green progress bar with
  "12 / 42" in muted 13. The progress row is its measured footnote line
  plus 10 pt, at least 28 pt (38.8 pt at font scale 1.6). It sits over
  the list and folds as the sets scroll: over the row's height the
  progress row slides up under the bar with them and fades, and a 2 px green progress line fades in on the
  bar's bottom edge, so Back, Finish and the progress stay in view.
  A check refused for a missing value shows "Enter weight" or "Enter
  reps" in red 12 semibold under its field, read out when it appears.
  Finish is the only way to finish (no Finish workout at the bottom): it
  opens the "Workout done" sheet with time, sets done, volume and new
  bests, then effort and note (the page's own fields too), then Save.
  The figures and fields scroll above the keyboard; Save stays under
  them, in reach.

Two lines, 88 px total, hairline between rows.
- Line 1 (40 px): 32 px check circle, then the set tag "A1" in accent
  12/600, then the full exercise name 17, never truncated (wrap to two
  lines if needed), then a swap symbol (two arrows) in muted on a 48 px
  target, spoken "Swap <name>"; it opens the swap sheet, as a tap on the
  name does. Right: last time "60 × 8" in muted 14.
- Line 2 (40 px): two number widgets side by side, each half the width:
  [ − 60 kg + ] [ − 8 reps + ]. Value 18/600 tabular, inputs at least
  64 px wide so "100" and "12.5" fit. Delta in green 12 under the widget.
  At font scale 1.5 and up the two widgets stack, each the full width.
- Blocks: header row 52 px (index in accent, names, sets done of total
  "2 / 6", a chevron or a green check), sets under it. One block is open
  at a time, nothing sticks. Opening and closing animate over 250 ms
  (ease in and out): the card grows or shrinks with its sets revealed from
  the top, they fade in or out, the chevron turns from right to down, and
  an opened block scrolls to the top of the list. A check keeps its block
  open while it has a pending set (focus to the next one, else one left
  behind); after its last set the next block with work opens, wrapping to
  an earlier one, and with nothing left every block closes. Focus lands
  once the target row is on screen. In a History session's edit mode a
  check moves nothing.
- A first set with no last time starts at 0 kg.

## Today

- No app bar. The screen title is the first thing.
- The item on a group-surface card (16 px padding at the sides, 14 top
  and bottom): a 40 px circle with the kind's symbol in its color on that
  color at 20 percent (dumbbell in accent, a runner in the modality
  color, a moon for rest, a green check once done), then the name 22/700
  over its line in muted 15. A planned day: "6 exercises · 18 sets"
  (gym) or "Bike · 4 × 4 min, 3 min rest" / "Run · Steady" (cardio),
  with " · changed for today" while a one-day change holds it; "Change"
  in accent 600 at the top right on a 48 x 48 px target; Start under it.
  Rest: "Rest day", "Nothing planned. Stretch and recover.", Change, no
  Start. A week of rest days with workouts to pick is a rest day too.
  No program and no cardio workout yet: "No plan for today" with "Set
  up your week" (opens Plan). While a session runs: "In progress · 3 of 12
  sets" in accent (cardio: the interval timer's state, "Round 2 of 4 ·
  Work", "Paused · …", or the time since its start), a program adds the
  progress bar in accent with the time since the start, and Resume; no
  Change. After the interval timer's Stop the line is "Timer stopped · 1:35"
  and Resume gives way to two halves 10 px apart: Save (primary) and
  Discard (red tinted). Saved today: the green check, the last session saved today
  under its saved name (also a run on a gym day), "Done · 12 sets · 3.1 t · 58
  min" in green ("3 of 12 sets" when some were skipped; cardio "5.2 km ·
  30 min · 5:46 /km"), "+1 more today" in accent (48 px target, opens
  History) when other sessions were saved today, and one tinted
  "Review"; no Change, no Start again. Buttons on the card are 50 px
  (the full primary button), so every target is at least 48 px.
- Change opens a sheet "Today, Tue Nov 3" with "Only today changes. The
  week plan stays." in muted, then Gym, Cardio and Other (Rest) choice
  lists with a check on today's item. A pick writes the one-day change;
  picking the week plan's own item clears it. While a change holds, a
  tinted "Back to plan: <item>" clears it.
- Review from Today opens the saved session read-only (a back button, no
  Edit, no Delete): the date 17/600 over the stats line in muted, then
  one group per exercise with "Set 1  80 kg × 10" rows, a set not done
  reading "skipped" in muted; cardio shows its values as label/value rows.
  A session with heart rate adds "avg 128 · max 164 bpm" in muted under
  the stats line. History's entry keeps Edit.
- A finished session opened from History opens Review from one list row,
  "Review" with a chevron, in its own group: the first item of the gym
  session (not in Edit mode), and the first group of the cardio form
  while nothing is typed. The value is Review's heart rate line in body
  muted; no line, no value. When the title and the value do not fit on
  one line (360 px at font scale 1.3 with "avg 188 · max 201 bpm"), the
  value goes under the title, as list rows do at font scale 1.5. Review's
  back button is spoken "Today" over Today and "History" over a session.
- 16 px gap. One group of 64 px rows sized for the home screen: the
  symbol in a 40 px circle of its color like the item card's, the name
  17/600 over a line of state 15 muted (green when it is good news), a
  chevron. First, when a newer release is out, "Update to v0.6.0" with
  "Tap to install" in accent (accent download symbol), "Downloading 42%"
  while the APK downloads (a tap then does nothing); Today checks for it
  on open. Then the active stretch routine (green; "Done today · 9 stretches ·
  10 min" in green with a check once stretched), the eating window
  ("Open · closes in 3 h 20 m" in green, or "Closed · opens 12:00",
  gray), and band sessions waiting ("2 new sessions", "From the band,
  ready to import", red heart); a row with nothing to say is left out.
  At large text the name and line wrap instead of cutting.
- 16 px gap. Bodyweight on one group-surface card (radius 20, 16 padding
  at the sides, 14 top and bottom), no chart (History has it):
  "Bodyweight" 17/600, under it on its own line a status in muted 13:
  "No entry yet", "Last: 83.4 kg · Oct 30", "Saved for today · −0.4 kg
  since Oct 30", or after today's save with 3 entries in 7 days "7-day avg
  83.2 kg · −0.3 kg/week" (the rate only when the week before also has
  an average). Then a row: − and + as 52 px squares (radius 12,
  Surface2, accent glyph 28) around the value on Surface2 (52 px tall,
  radius 12): the number 28/700 right-aligned in a 96 px slot (it grows
  with the font scale) and "kg" in muted 15. A tap steps 0.1 kg, a hold
  repeats (the shared stepper timing), 20 to 250 kg. Tap the number to
  type on the decimal keyboard; "83,5" and "83.5" both read. Text that is
  not a weight (also text longer than 7 characters) stays as typed with
  "Enter 20-250 kg" in red 13 under the
  row, and the button off. The button is the primary one: "Save" for a
  new day, "Update" when today has another value, "Saved" (off) when the
  value is today's entry. A valid typed value saves with one tap on the
  button or the keyboard's Done. The entry starts at the latest value,
  75.0 kg before the first.
- History's large title is the page switch: "Log" and "Progress" side by
  side in the title row, 34 bold, 16 px apart, Import as a round symbol
  button at the row's end. The open word is white with a 3 px accent bar
  6 px under it, as wide as the word and rounded; the closed word is
  TitleOff (#6C6C70, 4.0:1 on the page). Each word is a 48 px target and
  a tab with its selected state; the row is a heading spoken as
  "History". No "History" word shows. When the words do not fit, their
  size steps down a whole size at a time, not below 22. Android scales
  large text less than small text, so at font scale 1.6 on a 360 px
  screen they fit at 34. The title row does not fold. It stays at the top
  at full size and the page scrolls under it, with the hairline fading in.
  Both words keep their size, color and 48 px target at every scroll
  offset, so a switch never needs a scroll back up.
- History Log: the week title 17/600 centered between 48 px chevron
  buttons (accent, Surface3 at the first or last week). The week card on
  the group surface (16 px padding): "<done> of <planned> planned done"
  17/600 with the tail muted on the right, a 7-part bar (6 px tall, 4 px
  gaps, radius 3), the totals in muted 13 with tabular figures. Day rows
  are at least 56 px: a 40 px day column (weekday 12 muted over the day
  number 15/600, accent today), a 10 px dot (filled in the session's
  color; ring for rest, green once stretched or weighed; ring in the item
  color for today's open item; Surface3 for skipped, Surface2 for later),
  the title 17 (muted for rest, skipped and planned) over a muted
  13 line, "<k> PR" in green 600 and "<k> rep PR" in white 600 (no
  break inside it), a chevron on rows that open. Stretch
  runs add one muted 13 line each under the day's last row. Today's
  row is tinted with the accent at 12 percent.
- History Progress: section titles in muted 13 over grouped lists.
  Record rows: name over the date (and a green "New" chip), "62.5 kg × 6"
  bold on the right. Sets per muscle: a legend (8 px swatches), "Secondary
  muscles count half." in muted 11, then per muscle the name (88 px, 112 at
  large text), two 6 px bars (this week accent over last week Surface3,
  shares of the biggest count of either week) and "8 / 6" muted in a
  60 px column (96 at large text). Bodyweight: range chips 1M / 3M / All
  (48 px targets, the selected one on Surface3), a card with the latest
  value 24/700 and the change in green (muted when up), "7-day avg 83.2 kg
  · −0.3 kg/week" in muted 13 tabular on the next line when there is an
  average, the chart under it with the average as a 1.5 px muted line
  without points. Cardio rows: dot, type, the muted line, "Distance per session" dim
  11 over a 28 px sparkline in the type color with the first and last
  value and date in muted 11. A chip is 11/600 on its color at 18 percent.
- Detail screens (exercise, cardio type, the full exercise list) use the
  editor bar with Back. The exercise list: the search field, then list
  rows with the record or "No sets yet" muted on the right.
  Session rows: the date 15/500 (a green "PR" chip, else a white "Rep PR"
  chip, one chip per row) over the sets or the stat line in muted 15; the
  record set green 600, rep record sets white 600. Record points on a
  chart are green. "Most reps by weight" sits between the Best card and
  the sessions when it has two or more rows, at most six: "80 kg" over the
  date in muted 13, "× 8" bold tabular on the right. Its rows do not open
  anything. With two setup periods or more, "Est. 1RM per week" (or "Reps
  per week") sits between the Best card and "Most reps by weight": one row
  per period, newest first, the dates (17, tabular) over the setup in muted
  13 ("TP v4 · 4 sets · 5–8 reps"), the rate bold tabular on the right
  ("+0.8", "−0.3", "±0.0", or "–"). Both signs are white. A long program
  name ends with an ellipsis and the sets and reps stay. The rows have no
  chevron and do not open anything. TalkBack reads the dates, the setup and
  the rate in words ("Oct 2 to Nov 2, TP v4, 4 sets, 5 to 8 repetitions,
  plus 0.8 kilograms per week", "no rate").
- A strength exercise has a "Target" group after the setup periods, or
  after the Best card when there are none, and also when it has no
  session yet. For an exercise with weight the group title is "Target
  est. 1RM", because the chart above it shows the heaviest set. Cardio has none. Bodyweight on Progress has the same group
  under its card, with entries or without. The first row is "Target" with
  the value and a chevron: "100 kg" (a decimal only when needed), "12
  reps", "80.0 kg" (bodyweight, always one decimal), or "Not set" in
  muted. A tap opens the sheet. The second row shows only with a target
  and a result, and does not open anything: "At +0.4 kg/week" (or
  "reps/week") with "Mar 14" ("Mar 14, 2027" in another year), "More than
  2 years", "Not at this rate", or "No date" on the right; or "Reached"
  with the session date ("Reached" alone for bodyweight); or "No session
  since Nov 3" alone. Label and value are white
  body text with tabular figures. "kg/week" never breaks at the slash. No
  green or red, no arrows, no progress bar, no verdict words. TalkBack
  reads each row as one line in full words: "Target, 100 kilograms,
  button", "Target, not set, button", "At plus 0.4 kilograms per week,
  March 14, 2027", "Reached, November 20", "At plus 12.5 kilograms per
  week, more than 2 years", "At plus 1.0 kilograms per week, no date",
  "No session since November 3". A "Not at this rate" row speaks "Not at
  this rate" only.

## Stretch player

- Opening a routine shows a ready screen. A 56 dp full-width Start button
  begins a visible 3, 2, 1 preparation countdown. Exercise time starts after 1.
- Each stretch and side change waits for another tap. Skip also opens the
  next ready screen. Cardio work/rest intervals still advance automatically.
- Background is black while ready, preparing, or paused, and green while
  stretching. State is also shown in text.
- Screen margins are 16 dp. The top bar's sides are equal, 96 dp: Stop
  on the left, Back and Skip on the right, each a 48 dp target. The
  routine title is centered, up to two lines. Stop (an X), Back
  (backward-end) and Skip (forward-end) are 40 px round controls, a
  white symbol on white at 18 percent, readable on black and on green;
  Skip is dim when there is nothing to skip, Back on the first stretch. 10 px under the bar, the run's
  progress: one 3 px segment per stretch and side, 3 px apart (done white
  at 60 percent, the current one white, the rest white at 18 percent) and
  "3 of 12 · 6:30 remaining" in footnote at 75 percent white under it. The line under the
  stretch's name carries its length ("Left · Hold · 0:40", "10 reps ·
  1:00"); a ready screen shows no status line of its own, and the running
  states say Get ready, Hold, Move or Paused. Debug builds keep a ×20
  button under Start to test a routine quickly.
- One primary action stays at the bottom: Start, Pause, or Resume. Content
  scrolls above it on short screens or with large text. Controls never overlap.
- The stretch name and side appear above a photo demonstration: one man in
  a studio, on black, a start photo and a hold photo per stretch (Cat cow
  also has a setup photo), each from the side and from the front. Before
  Start, the guide shows each step for 2.6 s in turn, and the photo
  cross-fades in 300 ms when it changes. Play demo restarts the lesson.
  Change view switches between the side and the front and keeps the pose.
  Each step has a plain instruction.
  Play/Pause and Change view are 40 px round controls (48 px targets) over the image's
  bottom corners, 10 px in, a white symbol on black at 45 percent, like a
  video player's. The steps are a timeline: 26 px numbered nodes on a
  3 px line, each title under its node in footnote muted. Nodes before
  the shown step are accent with black numbers, the shown one also sits
  in a 34 px accent-tinted halo with its title white and semibold, later
  ones are Surface3 with muted numbers. The line runs between the first
  and the last node in Surface2. While the guide plays it fills in accent
  toward the next step; a tap on a step stops the guide, shows that step's
  photo and fills the line to its node. During the stretch the steps are
  hidden. The same demonstration heads the stretch editor at 208 px high.
- The photo sits in a black panel with 16 px corners, fitted whole: never
  cropped, never stretched. In the player the panel is as wide as the
  content and takes the height the other controls leave, from 240 px up to
  the photo's own 720:820 shape. When even 240 px does not leave room, the
  content scrolls above Start. The list thumbnail is the side hold photo.
- A 3D button at the top right of the ready photo and editor preview
  opens the full-screen athlete. Drag to rotate, pinch to zoom or use
  the slider to inspect a movement. Mirror switches sides. Reset restores
  the view. Back returns to the photo without starting the timer.
- Demo playback does not start the exercise clock. A new stretch or side
  opens with its demonstration playing. The Start button stays fixed below
  the scrollable guide, timer, and routine progress. The panel keeps the
  last photo until the next one has loaded, so it never shows empty.
- A held stretch shows the photo and instruction of the last step. A
  stretch that moves in reps shows the start photo for the first half of
  each half-cycle and the hold photo for the second, with the instruction
  of the last step that uses that photo. Paused reps stop on their photo.
- Right-side guides mirror the photo and swap left and right in the cues.
- Beeps and speech use Android media audio and its selected output. The
  notification is silent. Disconnecting headphones pauses active playback.
- A run's result is written once. A session the user deleted can come back
  only from a stale timer snapshot replayed after the delete. A run restored
  after process death whose routine was deleted meanwhile records nothing.
  Both are accepted limits (`SPEC.md`, Stretching).
- With no active routine (the user turned it off, or an import brought none),
  Today shows the first routine and the widget shows no routine.
- After an import the app shows the repaired data: at most one active routine,
  no routine row without its routine or stretch, and a settings row for the
  eating window (`SPEC.md`, Backup).

## Eating window

- Today row, in the grouped list under the workout: dot (green open,
  muted ring closed), "Eating window", secondary "closes in 2 h 10 m" or
  "opens 12:00", chevron. Tap opens a bottom sheet.
- Sheet, titled "Eating window", scrolls when it does not fit. First an
  elevated card, 16 dp inside, with the state in words: "Open · closes in
  2 h 10 m", "Closed · opens 12:00" or "Off", after a 10 dp dot (filled
  green when open, a muted ring otherwise). While the window is on, a day
  bar sits 14 dp under it.
- Day bar: the day from 00:00 to 24:00 as an 8 dp Surface3 track. The
  fixed hours are green, and a 2 x 16 dp white mark shows now. The opening
  and closing times sit 4 dp under the ends of the green in caption 12
  muted with tabular figures. Each label centers under its end, stays
  inside the bar, and keeps 4 dp from the other one when short hours bring
  them close. The bar is decorative, so screen readers skip it.
- Under the card, while the window is on, a tinted button 12 dp down:
  "Open now" or "Close now". It writes today's manual open or close,
  re-arms the alarms and closes the sheet.
- Then an elevated group 20 dp down: On (switch), Opens, Closes, Remind
  before. Opens and Closes are time steppers, 150 x 38 dp on Surface3,
  − and + on 40 dp sides with dividers, the time 19 bold tabular. They
  step 15 minutes per tap and repeat when held, like the number widget,
  and save once on release. The spoken labels are "Opens 15 minutes
  earlier", "Opens 15 minutes later", and the same for Closes. The hours
  never cross midnight and stay at least an hour long. A large font widens
  the stepper and keeps the time on one line. Remind before is a number
  widget from 0 to 120 minutes in steps of 5.
- The clock in the sheet moves on each minute while the sheet is open.
- Last 28 days, while the window is on: a group title, then an elevated
  card with four weeks of seven 12 dp dots in 28 x 24 dp cells, oldest
  first. A day with no manual open or close is filled green, a changed
  day is a green ring, and today is a white ring. Under the card the
  footer reads "Kept the hours on 20 of 27 days. A ring is a day opened or
  closed by hand; today is white." The count leaves today out. Days before
  the window was first turned on are filled #3A3A3C and not counted; the
  footer then adds "Grey days came before tracking." With no counted day
  yet it reads "Tracking since Nov 3." Screen readers hear the card as
  "Last 28 days" and the count.
- Widget: 2x1, surface #1c1c1e, radius 14. Left: 12 px dot. Then "Open"
  or "Closed" 17/600 and "2 h 10 m left" 13 muted on one line under it.
  Tap opens the app on Today with the sheet open.

## Cardio form and interval timer

- The cardio form is an editor screen with Save in the title bar. Its
  first group holds the date, then the exercise's fields in the
  exercise's order, then any field this session stored that the exercise
  no longer lists. Each number field is a number widget. Stroke shows its
  value with a chevron and opens a pick sheet.
- Values the form works out sit at the end of the group in body muted:
  the pace from time and distance ("5:30 /km"), and for a swim the
  distance from laps and pool length ("1000 m") and its pace per 100 m.
- Intervals, when the session has them: one row per work interval,
  "Round 1", with heart rate and watts as two stacked number widgets.
  Their spoken labels are "Round 1 heart rate" and "Round 1 watts".
  An empty heart rate field, the session's or a round's, shows the
  measured value as its placeholder in muted.
- Notes: Effort (1 to 10, spoken "Effort, 1 to 10") and Note. Under them
  a red text button, "Delete session" for a saved session or "Discard"
  for a new one, asks in a confirm sheet first.
- The interval timer is a live heart rate graph on black (#000000), drawn
  in a warm white ink (#f5f1ea). It shows no words: no title, no phase
  name, no "Round 2 of 4", no "bpm". Every text size on it is fixed in dp,
  so the system font size does not move or clip anything. Sizes below are
  for the 360 x 780 dp screen.
- Top: Stop at the left, a 48 dp ring with a square. The bpm at the right
  in Plex Bold 60, in the color of its zone. Under them the countdown in
  Plex Bold 136 with tabular figures, left aligned at 12 dp. A countdown
  that would not fit between the 12 dp sides, such as "10:00", gets a
  smaller size; "0:07" and "2:32" keep 136.
- The graph takes the rest of the height. Each section of the run is a
  column as wide as its seconds, 3 dp apart, so any interval exercise
  fits: no warm-up, one round, twelve rounds. Work columns are orange
  #ff8c1a at 10 percent; warm-up and rest are white at 3.5 percent. A 5 dp
  ink bar sits over the current section, and the work rounds' numbers sit
  under their columns in Plex Bold 17: the current one in ink, the others
  at 50 percent. A column narrower than 14 dp gets no number.
- The curve is a filled area from the bottom, on a range of 44 to 103
  percent of max. It never crosses from one column to the next. Each piece
  takes the zone color of its two values' mean: below 60 percent of max
  #5b3fd0, 60 to 70 #c03fa8, 70 to 80 #f0474a, 80 to 90 #ff8c1a, 90 and up
  #ffe14d. A piece over a gap of more than 6 s has a dashed top edge. The
  goal band, 85 to 95 percent of max, is hatched in yellow in the work
  columns. Black fades in over the lower part of the graph. A vertical
  ink line marks now; the newest value has a filled ink dot.
- States. Held (8 to 20 s after the last value): the bpm in ink at 40
  percent, a dotted line from the newest value to now and a hollow dot
  there. Searching: no bpm number, no dot, the curve so far stays. No band
  at all (no key, no permission, or no value yet in this run): the
  countdown grows to 156, the graph has no goal band, and each section
  fills with ink as its time passes (the current one at 92 percent, past
  work at 42, past rest and warm-up at 16). A link that drops after it
  sent values keeps the curve, with no bpm and no dot. No max heart rate:
  curve and bpm in ink, no goal band, a range of 80 to 190 bpm.
- Paused and Ready (before Start): the countdown is an outline at 55
  percent, the curve is at 32 percent, the now line is dashed, the bpm is
  ink at 45 percent, and the bottom button is Play on a yellow #ffe14d
  circle. Get ready shows the one digit, solid, with Pause. No run, or a
  done one: black with Stop only.
- Held and paused bpm are ink, not a faded zone color: a zone color at 40
  percent reads at about 1.6:1 on black. Inactive round numbers are 50
  percent, not 38: 17 dp bold is body text and needs 4.5:1.
- Bottom: Pause on a 68 dp ink circle, or Play on yellow. Debug builds add
  a small "×60" switch at the bottom left.
- When the phone may stop the app with the screen off, a 48 dp ring with a
  yellow battery and alert mark sits right of Stop. It opens the app's
  settings page. It takes no other room, so nothing moves when it goes.
- When a band link is set up and Mi Fitness holds the Nearby devices
  permission, a 48 dp ring with a yellow crossed-out band sits right of
  Stop, or right of the battery ring when both show. It opens the Mi
  Fitness app info page. It speaks "Mi Fitness interrupts the band heart
  rate every minute. Open Mi Fitness app info and turn off the Nearby
  devices permission for this workout."
- Screen readers: "Stop"; "Start timer", "Pause" or "Resume"; the
  battery button speaks "If the timer stops when the screen is off, allow
  Khon to run in the background in battery settings." The countdown
  carries the section as a polite live region ("Warm-up", "Work, round 2
  of 4", "Rest, round 2 of 4", "Paused", "Ready", "Get ready"), so the
  section is announced when it changes and the digits never are. The bpm
  is "Heart rate 142 beats per minute, 78 percent of max" or "Heart rate,
  no signal", not a live region. The graph is one node, "Heart rate graph".

## Frame

- A bar drawn over scrolling content (a tab's title bar, folding or
  pinned; the session bar and its folded progress line) takes the taps on
  its background, so a tap there never opens a row scrolled under it, and
  a drag that starts on its background scrolls the content (the content's
  own scroll, fling and stretch). A drag that starts on one of its buttons
  stays with the button. Its buttons keep their
  taps.
- The bottom nav is pinned to the bottom of the frame at all times. The
  content area scrolls above it. Short screens leave empty space above
  the nav, never below it.

## Forbidden

A card per item, per-row buttons, floating icons, captions above
inputs, uppercase labels, pill badges, "Updated …" lines, native color
and number chrome, helper sentences, more than one primary button, any
element that is not on the grid.

## Charts

Every chart has: dashed grid lines at round values with a label on the
left, a marker on every point, a value label on every point when there
are seven or fewer (else on the last and the highest), the last point
filled in accent with its unit, and dates along the bottom. The grid step
is the smallest of 0.5, 1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500 and
1000, then 1, 2, 2.5 and 5 times each higher power of ten, that is at
least a third of the value range, so the axis has at most 5 labels. A
chart leaves out a point whose value is not a number or is beyond 1e15.
Value labels never meet. The last point's label draws first, then the highest
point's, then the others from the newest to the oldest. A label draws only
when its box, grown by 2 px on each side, meets no label that already
draws; the others are left out. A line
without markers and labels is a defect. Every chart is 190 px tall
(Today and History alike). Axis and date labels 12/500 in muted; value
labels 12/500 muted, the last one 13/700 in white. The value axis is as
wide as its widest label plus 8 px, the right inset 8 px, so the chart
sits even between the screen margins. The exercise chart marks each setup
change with a 1 px muted vertical line through the plot at the first point
of the new period. A period without a point has no line.

The heart rate picture on Review is the one chart without markers and
value labels: it draws hundreds of 5-second buckets. It keeps the grid,
axis labels, insets and 190 px height of the other charts. The bpm grid
has 3 to 5 lines 10 or 20 apart. The curve is 2 px accent, a lone bucket
a 4 px accent dot. Gym set checks are 8 px muted ticks on the bottom grid
line; cardio rounds are Surface2 bands the full plot height behind the
curve. The range's start and end clock times sit under the two ends. No
legend, no caption, no colors per zone. The chart speaks as one line:
"Heart rate from 18:02 to 19:14, lowest 92 beats per minute, highest 164
beats per minute, 18 sets marked".

"Sets in order" follows a gym session's exercise groups, before Notes. Each
row is two lines and nothing to tap: the exercise name (ellipsis when
long) with the check's clock time on the right, over the set text with
the time since the set before and "151 bpm" on the right. Time and bpm sit
in fixed columns as wide as the group's widest value, in muted tabular 15.
Each row speaks as one line with full unit words.

The "Maximum heart rate" sheet holds one elevated group with a "Maximum"
row and a number widget in bpm (the measured value as its placeholder),
then a full-width Save, dim while the value is outside 100 to 230.

"Band heart rate" sits under it in the Health group, in the same row
style. The value on the right is "Off" with no key saved, "Needs
Bluetooth permission" with a key and no permission, and "On" with both.
Its sheet starts with one muted paragraph on what the link does and that
Mi Fitness loses the band during the timer. With no key saved, a "Band
key" group title, an elevated field in monospace (no autocorrect, no
suggestions), and a full-width Save, dim until the text is 32 hex
characters (an `0x` prefix and upper case are fine). Text that is not a
key shows "The key has 32 characters, 0 to 9 and a to f." in red under
the field. With a key saved, an elevated "Key saved" row, an "Allow
Bluetooth" primary button while the permission is missing, and a red
"Remove key" text button that asks in a confirm sheet first. The sheet
never shows a saved key, not even part of it. Below Android 12 the sheet
says only "Needs Android 12 or newer."

The target sheets ("Target bodyweight", "Target est. 1RM", "Target reps")
follow it: one elevated group with a "Target" row and a number widget in kg
or reps, empty or with the owner's own target and no placeholder, then
Save. Save is dim for text that is not a plain number inside the limits
and on the step (80.25 kg, 100.3 kg, 12.0 reps, "8x0", "-80"); the text
stays as typed. A comma reads as the decimal point.

A finished cardio Review with figures gets a "Heart rate" group after
Intervals: 48 px label and value rows in body, values white with tabular
figures, nothing to tap. "At or above 159 bpm" with "11:35"; or "Below
112 bpm", "112 to 130 bpm", "Above 130 bpm" with "7 %"; then "Round 1"
with "peak 168 · drop 41". No green or red for a value, no target line,
no arrows, no verdict words. Each row speaks as one line with full unit
words.

The cardio type screen's "At or above 85 %" chart labels its points as
minutes and seconds ("9:50 min" on the last); "In zone" labels percents
("86 %"). Both are ordinary charts, no point marked green.

The Load screen (the "Load" row under "Compare two periods", a plain row
with a chevron) has the nav bar "Load" with Back. "Load per week" is an
ordinary chart of week loads, its dates the Mondays. Under it, 24 px down,
sits the year grid on the page background, not in a group. A header line
holds the weekday letters in muted 12, centered over their columns. Each
week is one row, newest at the top: the short month name ("Nov") in muted
12 on the row whose drawn days hold the month's first day, then 7 equal cells 14 px
high, 2 px apart with 3 px corners, then the week's load in muted 12 with
tabular figures. The month and load columns are as wide as their widest
text ("Sep", "0000" or a longer load), so every row's cells line up. A day
with a load is accent at 30, 50, 75 or 100 % alpha by its step. A day with
sessions but no load is Surface with a 1 px muted outline, and a day
without a session is Surface. Rows sit 2 px apart and grow with a large
font. Nothing is tappable, the whole page scrolls, and each row speaks as
one line ("Week of November 23, load 412, 4 days").

The Nights screen (the "Nights" row under "Compare two periods", a plain
row with a chevron) has the nav bar "Nights" with Back. One group holds two
figures side by side, each a 24 bold length over a muted caption: the
average on the left ("average · last 14 nights", or "average · 11 of 14
nights"), the shortest on the right ("shortest · Nov 3"). With no night in
the 14 days each figure is a dash. Under them sits the bar chart of the 14
days, oldest left. Every bar is indigo (`K.Night`, #5E5CE6), 10 px wide with
4 px top corners, one color for every night. The axis starts at 0 and ends
at the next 2 hours at or above the longest night, 8 hours at least. Dashed
guide lines with muted 12 labels ("0 h", "4 h", "8 h") follow the other
charts. Under each bar is its weekday letter in muted 12, today in bold
accent, and under the letter up to two 6 px dots in the colors of that
day's finished sessions. A day without a night has no bar. Each day speaks
as one element ("Tuesday, November 3, 5 hours 40 minutes, GYM"). The
section "Night before a session · last 8 weeks" follows with one row per
title: the title, and on the right the length over a muted count ("7
nights"). Missing access, a failed read, and no data reuse the Heart rate
data card, a card with "Try again", and one muted line.

The Log's night line uses the style of the stretch lines (muted, small,
tabular) and may wrap. Review's "Night before" and "Asleep" rows sit in one
group after the heart picture; the length is white and the clock range
muted. Compare's "Nights" values use the color of every other value.
