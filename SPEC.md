# Khon Fitness

Android app that replaces the Notion "TP v3" page. One person, one phone, no
account. Decisions below were settled in an interview on 2026-09-08.

## Why

The Notion setup duplicates a template per session, needs a manual date edit,
and a swap touches four places. It records nothing about weight or reps, so
there is no progress to look at.

## Stack

- Kotlin, Jetpack Compose, Material 3, dark theme only, English only.
- Room (SQLite) on the phone. No server. minSdk 28 (Health Connect floor).
- Health Connect is read only. The app reads exercise sessions, heart rate,
  distance, and sleep sessions. It writes nothing back.
- Signed APK on GitHub releases. Same keystore every release.
- Repo: `personal/khon-fitness`. Package id `dev.mirzohidkhon.khonfitness`.

## Phases

1. Gym: programs, live session, exercise progress, history, bodyweight,
   backup, update check.
2. Cardio: cardio exercises, modalities, interval timer, manual entry,
   Health Connect import.
3. Stretching and eating window (0.4): a daily stretch routine on Today
   with a full-screen 3D player, and an eating window
   with fixed daily hours, open-early and close-late taps, reminders, and a
   small widget that shows open or closed. Task list: docs/TASKS-0.4.md.

Each phase ships as an installable APK.

## Navigation

Three tabs.

- Today. Top: today's item on a card with a one-line preview (6
  exercises · 18 sets, or Bike · 4 × 4 min, 3 min rest), "Change" and one
  Start button. Change opens a sheet for today only: a pick writes a
  one-day change (the week plan stays), picking the week plan's item or
  "Back to plan" clears it. Change hides while a session runs and after
  any session is saved today. While a session runs: its sets done or the
  interval timer's state, and Resume. Once saved: the last session saved
  today under its own name, whatever the plan held, "Done" with sets (d of
  n when some were skipped), tonnes and minutes (cardio: km, minutes and
  pace; minutes rounded to the nearest, as in History and the finish
  summary, so 3 min 40 s is 4 min), one Review button that opens the session read-only (no Edit;
  History keeps Edit), and "+1 more today" to History when other
  sessions were saved today. A week of rest days is a rest day with
  Change. With no program and no cardio workout yet: "No plan for today"
  and "Set up your week". Under it one group of rows: a newer
  release to install (Today checks on open; tap downloads and installs,
  the row shows the download percent), the stretch routine, the eating
  window, and band sessions waiting for import. Below: a bodyweight card
  with the last entry, or after today's save the 7-day average and its
  change per week (else the change since the day before), − and + that step 0.1 kg (hold repeats, 20 to 250 kg), the value
  to type (comma or dot), and one button: Save for a new day, Update when
  today has another value (the save replaces it), Saved (off) when the
  value is today's entry. Text that is not 20 to 250 kg stays, shows
  "Enter 20-250 kg", and turns the button off. Today follows the date: a
  new day shows at the next minute or on resume. The home-screen widget's
  Start resumes a running session, else starts today's item; once a
  session is saved today it only opens Today, never a second session.
- History. Two pages, Log (the default) and Progress, named side by side
  in the large title as tabs (the open one marked). The title row stays
  at full size while the page scrolls, so both tabs work at any scroll
  position. Each page keeps its own
  scroll position and state (the week shown, the bodyweight range), also
  across page and tab switches. Today's date is read again on resume and
  at midnight in the phone's time zone, so a day of 23 or 25 hours at a
  clock change turns over at its real end; every range ends at today, so a later-dated session or
  weight counts nowhere. A session belongs to the day it started.
  - Log: one week at a time, "‹ Nov 2 – 8, 2026 ›". ‹ stops at the week
    of the first session (this week when none), › at this week. A week
    card: "<done> of <planned> planned done" and "<n> to go" (this week,
    open planned days from today on), else "<n> missed" or "Full week";
    a 7-part bar (done day in its item color, open planned day gray, rest
    near black); "<sets> sets · <t> lifted · <min> min cardio · <km> km ·
    <n> stretches" over the week's finished sessions and stretch runs.
    Minutes are summed in seconds, then rounded to the nearest minute. Planned = the item each day had:
    past days keep theirs, a one-day change counts. Then one row per day,
    Monday to Sunday: a finished session (gym "d of n sets · t · min",
    cardio "km · min · pace", "Health Connect" when imported, "<k> PR"
    in green when the session set records, "<k> rep PR" when it set rep
    records) opens the session with Edit and a Review row;
    two sessions on a day give two rows; "Rest" with the bodyweight
    ("83.0 kg") when present; under a day's last row one line per stretch
    run, "Stretch: Daily · 10 min" ("· 2 skipped" when some were skipped,
    "Stretch: Daily · skipped" when none was done); "Skipped · <item>" for a past planned day; "Today:
    <item>" opens Today; "In progress · d of n sets" opens the running
    session; "Planned: <item>" for a later day.
  - Progress: personal records, sets per muscle this week / last week,
    bodyweight (1M / 3M / All, the change since the range's first entry,
    the 7-day average and its change per week, the average as a second
    line in the chart, the typed target and its date; see Targets),
    cardio of the last 30 days per type (sessions, km, time, pace, a
    sparkline "Distance per session" with the first and last value and
    date). Every type with a session ever has a row; one without sessions
    in the 30 days says "No sessions in 30 days". A type opens its detail: pace, average heart rate, heart rate
    in work intervals (else time), time at or above 85 % and time in zone (see
    "Heart rate"), and its sessions. Each section without
    data shows one line.
  - Compare two periods: the first row of the last group of Progress. Two rows name the
    left and the right column's period as a date range ("Oct 3 – Oct 30",
    with the year for a date outside this year); the defaults are the 4
    weeks before and the last 4 weeks. A tap opens one choice list: Last 4
    weeks, The 4 weeks before (the 28 days before those), Last 12 weeks,
    The 12 weeks before, This year, Last year, then each program with a
    finished session (from its first to its last session), then Custom
    dates with From and To (a From after the To moves the To to that day).
    The choices survive rotation and a process restart. Under them, both
    periods side by side, the left one first: days, gym sessions, done
    sets with reps, sets per week, lifted, cardio sessions, cardio time,
    distance and stretch runs; bodyweight average and entries; sets per
    muscle per week (the same rule as above); the best set of each
    exercise; and per cardio type its sessions, distance and pace. A value
    that does not exist is "–"; a group or cardio row with nothing to show
    is left out. The screen states numbers only: no verdict, arrow or color
    tells which period is better.
  - Load: the row under Compare, there only while a session of the last
    52 weeks has a load (see "Heart rate"). Its screen has "Load per week",
    a chart of the weeks with a load among the last 12 (it needs 2 points),
    and a grid of the 52 weeks to the current one, newest at the top: one
    row per week, the month name on the row whose drawn days hold the
    month's first day, a cell for each day from Monday to Sunday, and the week's load on
    the right. A day with a load is accent in 4 steps, a day with only
    sessions without a load has a muted outline, and a day without a
    finished session is a plain cell. Days after today are not drawn.
    Nothing on it can be tapped. A row speaks as "Week of November 23,
    load 412, 4 days", or "no load", with the count of days that have a
    session. The screen follows the maximum and new reads while it is open.
- Plan. A "+" adds a gym program, a cardio workout, a stretch routine or
  an exercise. This week: Monday to Sunday as seven day symbols (gym,
  run, bike, swim, other cardio, rest) under the day's letter, today's
  letter in accent, and a dot on a day that a one-day change set. A tap
  on a day selects it, rings it, and names its item in full under the
  strip; today is selected first. On a screen too narrow for seven 48 dp
  columns the strip scrolls sideways. Edit opens the week plan. Then the gym
  programs (the active one filled; blocks, sets and "Every Tue, Sat" from
  the week plan, or "Not in the week"), the cardio workouts (type pill,
  name, plan; archived ones last under Archived), the stretch routines,
  and the Library: Exercises (strength only, searchable, grouped by
  muscle, archived ones under one closed "Archived (n)" row) and Stretches. Settings (export, import, check
  for update) opens from the gear on Today.
- A cardio workout's type (bike, run, swim, row, or one the user adds
  with "New type…" in the workout's editor: name and color) colors it on
  Today and in History. The type is stored on the workout, so a change
  also retypes and recolors its past sessions; the editor says so.
- A finished session opened from History has one row, "Review", that
  opens the same read-only Review as Today's Review button. On a gym
  session it is the first item of the list; Edit mode hides it. On the
  cardio form it is its own group above the form, and it shows only
  while nothing is typed, so a tap never drops a typed value. An
  unfinished session has no such row. The row's value is Review's heart
  rate line ("avg 121 · max 163 bpm") in muted, and it follows the read
  while the screen is open. With no line the row has no value. A screen
  reader hears "Review, average 121, maximum 163 beats per minute,
  button", or "Review, button".
- Review's back button names the screen under it: "Today" over Today,
  "History" over a session screen. Back returns to that screen with its
  open block and scroll place. When the session is deleted while its
  Review is open, Review and the session screen both close and History
  shows.

## Exercise progress

A record is the heaviest weight lifted. The best set of a session is the
heaviest weight, then the most reps at that weight. A session sets a
record when its best set beats every earlier session's; a tie on weight
and reps keeps the record with the earlier session. Only done sets with
reps count (a 0-rep set never does). No estimated 1RM is shown as a value.
The rate per setup below is the only place that uses one.

A rep record is more reps at a weight already lifted. A done set above
0 kg is one when an earlier session has a set at its weight or heavier
and every such set has fewer reps. A set of the same session that is as
heavy or heavier with as many reps or more takes its place (of two equal
sets the first one counts), and so does the session's weight record set.
Most weeks hold no weight record, so this is where most progress shows.
A 0 kg exercise has no rep records: more reps there is a weight record.

History's Progress lists every exercise's record, newest first: five
rows, then "All <n> exercises", a searchable list of every strength
exercise (its record, or "No sets yet") that opens each one's detail. "New" marks a record set this week. The
Log's "<k> PR" counts the session's exercises that set a record, not an
exercise's first session. The finish sheet's "New bests" uses the same rule
and the same count. "<k> rep PR" and the finish sheet's "Rep records"
count the exercises with a rep record and no weight record. The finish
sheet compares with every other session, also later ones when an old
session is edited.

An exercise's detail (from a record row) shows the Best card ("62.5 kg × 6
· Oct 29"), a chart "Heaviest set per session" with record points green,
and every session newest first with every saved set ("60×8 · 62.5×6 ·
60×5 skipped", the record set green, rep record sets bold, skipped sets
dim, a "PR" chip for a weight record, else a "Rep PR" chip), each opening
the session. Between the Best card and the sessions, "Most reps by
weight" lists the sets that no other set matches in both weight and reps
("80 kg" and its date, "× 8"), heaviest first, at most six, when there
are two or more. A session whose sets were all skipped lists with no chart point. An exercise without sets
shows its muscles and "No sets yet".

A program change shows on the exercise as a change of setup. The setup of
a session is its program id, the count of the exercise's set rows (every
status) and the rep range of its first row. A period is a run of sessions
with one setup. A single session inside a run is a one-day deviation and
stays in the period before it (or the next one when there is none before).
The latest run is always a period. After the single sessions join, two
neighbor periods with one setup are one period, so A A B A is one period
and A A B is two. A renamed program keeps its id, so it is
no change. When an exercise has two periods or more, its detail shows
"Est. 1RM per week" between the Best card and "Most reps by weight", or
"Reps per week" for an exercise that never had a counted set above 0 kg.
One row per period, newest first: "Since Nov 3" or "Oct 2 – Nov 2" (the
year only when it is not this year) over "TP v4 · 4 sets · 5–8 reps", and
the rate on the right. The rate is the least-squares slope of the session
values per week: the best Epley estimate (weight × (1 + reps / 30)) of the
counted sets above 0 kg, or the most reps for an exercise without weight.
It needs 3 valued sessions over 14 days or more, else the row shows "–".
It rounds like the bodyweight trend ("+0.8", "−0.3", "±0.0"). The app
says nothing about which setup was better. The "Heaviest set per session"
chart draws a thin muted vertical line at the first charted session of
each period after the first. A period with no charted session gets no
line.

One bodyweight entry can move a kilogram from water alone, so the trend
uses a 7-day average: the mean of the entries from 6 days before a date to
that date, shown only with 3 or more entries. The change per week is
today's average minus the average that ends 7 days earlier ("7-day avg
83.2 kg · −0.3 kg/week", "±0.0" inside 0.05 kg). History's chart draws the
average for each entry as a thin muted line; its first days use entries
from before the range.

### Targets

The owner can type one bodyweight target and one target per strength
exercise. The app never suggests a target and never prefills one. The
targets live in the settings DataStore next to the maximum heart rate, so
a backup does not carry them, and Reset removes them. An empty field
removes the target.

The sheet checks the text as typed, before it changes a character. It
takes ASCII digits with at most one point or comma, 16 characters at
most, and a comma is the decimal sign. Leading zeros keep the value, so "0080" is 80. The value
must be inside the limits and on the step of its kind. Anything else
(a letter, a sign, a space, a second separator, digits of another script)
turns Save off, stores nothing, and stays in the field. The − and + steps
stay inside the limits.

- Bodyweight: 20.0 to 300.0 kg, one decimal as typed ("80,5" is 80.5,
  "80.25" and "80.10" are refused). The app stores it with the entry date and the exact 7-day
  average of that day as the sum and the count of its entries, else the
  latest entry, else nothing.
- Exercise: the est. 1RM in kg (1.0 to 500.0, steps of 0.5, so "100.50"
  is 100.5 and "100.3" is refused) for an exercise with a counted set
  above 0 kg, else reps (1 to 500, whole, so "12.0" is refused). The app
  stores the unit with the value. A target of the other unit reads as
  not set, and the next save replaces or removes it. When the unit
  changes while the sheet is open, the sheet closes and its text is lost.

A stored target reads as none unless each number in it is a plain
decimal (no exponent) of at most 12 characters, the value is inside its
limits and on its step, the stored sum and count are positive, the count
is at most 1000, and the entry average is from 20 to 300 kg. The date
must parse. A date after today counts as today's entry. A bodyweight
record from before the sum and count holds one average; the app reads
that average as exact.

The second row of a target shows when the trend reaches it. It uses
measured values only and names the rate it used. Each date comes from the
exact rate, not its rounded text.

For an exercise, the first session on or after the entry date at or above
the target is "Reached" with that session's date. Else, when the newest
valued session is more than 28 days before today, the row reads "No session
since Nov 3" (that session's date) with no rate and no date. Else the app fits the
least-squares line of "Est. 1RM per week" through the valued sessions of
the last 56 days (today and the 55 days before). It needs 3 such sessions
over 14 days or more; else it shows no second row. A slope at or below
zero, or a rate that prints "±0.0", is "Not at this rate". A line that is at
or above the target today, or was there on an earlier day, gives "No date"
next to the rate, because no session reached the target. Else the date is
the first day after today on which the line is at or above the target, or
"More than 2 years" when that day is more than 730 days away.

For bodyweight, the direction is the sign of the target minus the exact
stored average. Without a stored average, or when the two are equal, the present
7-day average gives the direction; equal again is "Reached". The target is
"Reached" once the exact present average is at or beyond it that way, so
an average of 80.04 has not reached 80.0 on the way down although it
prints 80.0. Without
the present average or the one 7 days earlier there is no second row. A
rate of "±0.0" or a rate the other way is "Not at this rate". Else the date
is today plus the days the distance needs at that rate, rounded up, or
"More than 2 years" past 730 days. For example: stored 83.2, present 82.0,
−0.3 kg/week, target 80.0 gives today plus 47 days.

## Copy and chrome

Layout rules live in DESIGN.md. They bind the mockup and the app.

No section labels, no helper sentences, no pill badges. A screen has a
title, the content, and the buttons. Status shows as color or an icon,
not a word in a capsule. Every string on screen must earn its place.
Number inputs show the value and a unit suffix only. No caption above,
no native spinner arrows. The accessible name lives in the aria-label.

## Data model

- Exercise: the one unit for gym and cardio. Fields: name, kind
  (strength | cardio), notes (short text, shown in the set row hint),
  archived flag, builtin flag.
  - Strength: primary muscle group, secondary muscle groups (zero or
    more), weight step in kg (default 2.5). Muscle groups are a fixed
    list: chest, upper back, lats, shoulders, biceps, triceps, forearms,
    core, lower back, glutes, quads, hamstrings, calves. Hyperextension is
    lower back primary with glutes and hamstrings secondary.
  - Cardio: modality (bike, run, swim, row, or any the user adds),
    intensity (low | moderate | high), structure (steady, or intervals
    with warmup sec, work sec, rest sec, rounds), and the fields it logs
    (time, distance, average heart rate, watts, laps and pool length for
    swim). Seeded: Norwegian 4x4 = bike, high, intervals 4 x 240 s work
    / 180 s rest. Zone 2 run = run, low, steady. Zone 2 swim = swim, low,
    steady. Tabata bike = bike, high, 8 x 20 / 10.
  Library seeded from a public-domain dataset plus the 14 exercises in
  TP v3 plus the cardio seeds. The user can add, edit, archive, delete
  (only when no session uses it), and merge two exercises into one
  (history moves to the survivor). Merge asks first: "Merge A into B?
  12 sets and 4 sessions move to B. A is deleted." Merge then moves every
  row (set logs, cardio sessions, program rows, plan days, dated changes)
  and deletes A in one transaction. There is no Undo. If A or B is gone
  by then, or they are the same exercise, nothing is written and the
  editor stays open with "Not merged: one of the two exercises is gone."
  Once a session, a program or the plan uses an exercise, its kind is
  fixed.
- Every closing action of an editor (Done, Back, Archive, Unarchive,
  Delete, Merge, and Save, Discard and Back in a session or cardio form)
  runs once: a second tap, or a second exit in the same frame, does
  nothing. A delete or merge that is refused when it runs keeps the editor
  open, and the next action works.
- Modality (shown as "Type"): name, color. Seeded bike, run, swim, row. User can add one in a cardio workout's editor.
- Program: name, active flag, ordered list of blocks. One program is
  always active. Turning another program on moves the mark; deleting the
  active program gives it to the first one left. The last program cannot
  be deleted.
- Block: one or two exercises, superset flag (only meaningful with two).
  Per exercise in the block: set count, min reps, max reps.
- Session: date-time (editable, can be backdated), what was done: a
  program snapshot (gym) or a cardio exercise snapshot, note, effort
  1-10, finished flag. Clock facts, all nullable: `timedFrom` and
  `timedTo` (the workout's range, see "Heart rate"), `startedElapsed`
  (elapsed realtime at the start of a gym session), `timerRun` and
  `timerDone` (the numbers of the latest timer run that started and of the
  latest one that committed), and `linkedIds` (Health Connect record ids
  merged into this app session).
- SetLog: session, exercise, set index, weight kg, reps, status
  (done | skipped | pending), `checkedAt`. Every tap saves. Reopening
  resumes an unfinished session.
- IntervalLog: one per work round, with typed average heart rate and
  watts, and `startedAt`, `endedAt`: the clock times of that round. A
  round has both or neither.
- SessionHr: at most one per session, written only by the heart rate
  reader, "Remove", session delete, and backup import. It holds the range
  that was read, a state (filled, waiting, none, off), the 5-second
  buckets as `offsetSec:bpm`, the sample counts, the packages, and the
  average and maximum (filled only). It has no foreign key, so every path
  that deletes a session deletes this row too.
- CardioLog (phase 2): per type fields, see below.
- Bodyweight: date, kg.
- WeekPlan: seven rows, each one item: a program (gym day), a cardio
  exercise, or rest. This is the template. It fills future dates.
- DayOverride: date, item. A per-date change that wins over the template.

Sessions store a snapshot of the program, so editing the program later never
changes what history shows.

Editors save drafts late. A new program is written on Done, or when Add
block needs it as the block's home; Add block saves it as Done would, with
its name and Active choice, and from then on it stays when left without
Done. A new program left before Done or Add block writes nothing. A new
block is written together with its first exercise; leaving before that
writes nothing.

A new routine is not a draft. "Stretch routine" under "+" on Plan writes it at once, named
"New routine", with no stretches, after the other routines, and active
only when no routine existed before it; a second tap while that write
runs makes nothing. The editor then opens on it. Each edit writes at once,
leaving keeps the routine, and Delete removes an unwanted one.

Every delete or remove asks first: an exercise, a program, a block, an
exercise taken out of a block. Deleting a program deletes its blocks and
their exercises, and turns plan days and dated changes that held it into
rest days from today on. Days before today keep it, so History still
counts them as planned and names them "Deleted program" ("Deleted
workout" for a cardio exercise that is gone). Deleting a block deletes
its exercises.

## Live session

- One scrolling list. One block is open at a time: at first the first block
  with a pending set, others collapsed with a check when done. Tap any
  header to open it (the open one closes); tap the open header to close it.
- Superset blocks show sets in order A1 B1 A2 B2 A3 B3. Non-superset blocks
  show all sets of A, then all sets of B.
- Each set row shows last time's weight and reps, prefilled. Tap the check to
  log as shown. A check needs reps above 0 and, unless the exercise steps by
  0 kg (bodyweight, such as Push-up), a weight above 0. Otherwise the set
  stays pending and the row says "Enter weight" or "Enter reps" under the
  field. The stored set decides, so a value typed just before the tap counts. Tap weight or reps to edit: the field takes keyboard input
  and has +/- steppers on both sides. A tap steps once; a held stepper
  repeats faster and saves once on release. The rep range shows as a hint.
- When you beat last time, the row shows the delta in green next to the
  value, for example "+2.5" or "+1 rep".
- After a check, focus moves to the next pending set's kg field in the same
  block (else one left behind), so you can type or step at once. After a
  block's last set the next block with a pending set opens, wrapping to an
  earlier one; with nothing pending every block closes.
- No progression suggestions. No rest countdown on gym days.
- Swap: tap the exercise name or the swap symbol beside it, pick a replacement from the library or add one,
  then choose scope: this session only, or update the program. A swap changes
  the sets at that block and slot. "Update the program" changes the program
  row at the same position: blocks in (order, id), rows in (slot, id), rows
  whose exercise is gone left out, as the session numbered them. A second
  swap after a session-only one still reaches the program.
- Session start stores the session's origin outside the database (program,
  start time, and a fingerprint of every block and row of the program).
  "Update the program" changes the program only while the session is
  unfinished, its origin is there, and the program is exactly as it was at
  the start or after the last update from this session. Any change to the
  program's blocks or rows since (order, exercise, sets, reps, a block or
  row removed or added) refuses: only the workout changes, and a sheet
  says "The program changed after this workout started. Only this workout
  changed." Finish and Discard remove the origin; an import (both modes)
  and Reset remove every origin. Origins are not in the backup.
- Discard workout asks first: "Discard this workout? 3 checked sets are
  lost." Cancel keeps everything.
- Finish sits in the header only. It shows a summary: time since start,
  sets done, total volume, new bests, rep records, then effort and note (the same values
  as the page's fields), then Save. Save finishes the session: unfinished
  sets become skipped and stay visible as empty rows in history. A set
  checked with 0 reps (older versions allowed it) counts as not done and
  never as a new best. Save and Discard leave once: a double tap never
  finishes twice or closes Today. Save lands on Today, also for a session
  opened from History's "In progress" row.
- History sessions are editable after the fact. There a check changes the
  set and nothing else: no block opens or closes and no field takes focus.
- Each edit of a session's date, effort or note, and the timer's duration,
  saves only that field, so quick edits in a row, in the page or the
  summary, never undo each other.

## Loads

Kilograms everywhere. One step per exercise, default 2.5.

## Cardio (phase 2)

Starting a cardio item opens its session. Steady exercises show the
fields of the exercise. Interval exercises open the interval timer, or
show one row per work interval for manual entry.

- Swim fields: pool length (default 25 m), lap count, total time, stroke.
  Distance and pace per 100 m are computed.
- Run fields: distance, time, average heart rate. Pace is computed.
- Bike fields: time, distance (optional), average heart rate, average
  watts.
- Interval structure adds one row per work interval with average heart
  rate and watts or pace. Rest length comes from the exercise.
- Every cardio session has a note and effort 1-10.
- A new entry saves only with a time, a distance or laps above 0. Until
  then Save is off and the form says "Enter time or distance". The form
  always shows Time, also for an exercise that lists only heart rate or
  watts. Save checks the stored row with the form's edits, so a time the
  timer stores after the form opened counts. The data layer checks the
  same rule again when Save runs; a refusal writes nothing, keeps the form
  open and shows the line. A saved session edited from History keeps Save
  on and is not checked.

## Interval timer

- Open from Today when the item is an interval cardio exercise. Tap Start
  timer for a three-second preparation countdown. Work/rest phases then
  advance automatically.
- Full-screen countdown over a live heart rate graph of the run, one
  column per section, colored by heart rate zone (DESIGN.md, "Cardio form
  and interval timer"). The screen shows no words.
- Three short beeps before each phase switch, one long beep at the end.
  Screen stays on. A foreground notification keeps it running when the
  phone is locked, with pause and stop.
- On finish, the app creates the session prefilled with the exercise and
  one row per work interval. You add HR or watts and save. Save of an
  unfinished session lands on Today, wherever the form was opened; Save of
  an edit to a saved session goes back to History.
- Each run has a number. The Start action, on the screen or in the
  notification, writes `timerRun + 1` to the session and takes the anchor
  (wall time and elapsed realtime at that instant). Ready takes no anchor,
  and Stop on Ready stores nothing. Every time of the run is the anchor's
  wall time plus the elapsed realtime since it. A work round gets its start
  when work begins and its end at its last second, Skip, or Stop. A pause
  stays inside its round.
- A run is trusted while its clocks stay in step at every restore and at
  its end. A reboot, a changed phone clock, or a snapshot of the older app
  version makes it untrusted for good. On finish and on Stop one
  transaction writes the duration (only when the owner typed nothing since
  Start), and for a trusted run the range and every round's times. An
  untrusted run writes null clock fields. The commit of run n is accepted
  only while `timerRun` is n, `timerDone` is not n, and no import or reset
  ran since the commit began. A replay or an older run writes nothing. The
  snapshot of an ended run goes only after its commit returns; a failed
  commit runs again at the next app start.
- After Stop, or after the last round, the timer stores its time. If you
  leave the form without saving, Today shows "Timer stopped" with Save
  (the form with the time and rounds) and Discard, not Resume. The stored
  time decides, so this holds after an app restart too.
- Import: a manual Import button in History reads new exercise sessions from
  Health Connect and shows them as drafts. Confirmed sources: Samsung Health
  and Mi Fitness both write session, heart rate, and distance. Neither is
  confirmed to write swim laps or interval splits, so those fields stay manual.
  Nothing is saved until the user confirms a draft.
  A draft that is already imported saves nothing, so a second tap adds no copy.
- A band record is already imported when its id is in the `sourceId` or the
  `linkedIds` of any session. Ids match as whole ids, so `id1` does not claim
  `id10`.
- A band cardio record is covered, and does not show, when an app cardio
  session has a run range (`[timedFrom, timedTo)`, finished or not, under the
  date and length rules of the heart rate range), its exercise has the
  record's modality (an archived exercise counts), and the overlap is at least
  half of the record and at least half of the run. Touching ends overlap by
  zero. A record of unknown modality is never covered. A gym session never
  covers a band record. Band strength records stay hidden.
- The rule runs on each band record before records that overlap are grouped
  into one draft, so a group of records that are not covered one by one always
  shows. Records of one modality that overlap, also through a chain, form one
  group, in any input order. The list and the Today count use the same
  function and read the claimed ids, the run ranges and the exercise
  modalities in one Room read transaction.
- An import takes the timer lock and writes nothing while an ended timer run
  still waits for its commit: a result in the pending store, or a saved
  snapshot that has ended, or reaches its end now, before the startup restore
  moved it. Inside its write it checks every record of the draft again. It
  returns saved, already imported, covered, or timer result pending. A saved
  import stores the band's start and end as its range and asks for a heart
  rate fill. A timer that still runs does not block an import, so that case
  still gives two sessions.
- For a pool or open water swim, Import reads heart rate over the full
  range after it groups overlapping workouts. A record can start before
  the swim. Only readings from the swim count, up to but excluding its
  end. The draft shows an average only for a complete reading. Confirming
  the draft saves the readings and the swim together. The editable
  average fields stay empty, including those for individual rounds.
- A failed write leaves nothing of its draft. "Import all" goes on with the
  next draft, and the list is read again after each import or batch. The
  Import screen asks for one heart rate fill each time it opens.

## Band heart rate

- During an interval run the timer reads live heart rate from the owner's
  Xiaomi Smart Band 9 over Bluetooth and shows it next to the countdown. The
  link starts when the run begins (Start timer) and stops at finish, Stop,
  or when the service ends. A stretch session never starts it. Mi Fitness
  loses the band for that time and gets it back after the timer.
- It needs Android 12 or newer, the Bluetooth connect permission, and the
  band's 32-character key. Mi Fitness bonds the band; the app has
  no pairing flow and no band picker.
- Settings has a "Band heart rate" row under the maximum heart rate. Its
  sheet takes the key, removes it after a confirm, and asks for the
  permission. When Android no longer shows the permission dialog, the
  button opens the app's settings page.
- The key lives in its own DataStore file (`band_link`), apart from the
  other settings. A backup does not carry it, and Reset does not remove
  it; Remove key does. The app never logs it and never shows a saved key.
- The run's trace is the list of the band's values with the run time of
  each, one per second at most (a second value in the same second
  replaces the first). A value joins it only while the run counts: not
  paused, not in get ready, not before Start, not after the last round.
  The graph draws it. The trace lives in memory only and is empty again
  after Stop, the run's end, a new run, or the end of the timer service.
  A removed key stops the link but keeps the trace. After process death
  the graph starts again at the restore point.
- Mi Fitness takes the band's serial port back every 60 s while it holds
  the Nearby devices permission. Each time the band shows "Connection
  restored" and sends no heart rate for 10 to 14 s. While a band link is
  set up and Mi Fitness holds that permission, the timer shows a button
  that opens the Mi Fitness app info page, before Start too. The owner
  turns the permission off there for the workout. An unfinished cardio
  form then shows "Turn Mi Fitness back on" until the permission is back:
  without it Mi Fitness cannot sync the band.
- The app stores each value the band sends during the run in the
  `band_hr` table: the run's session, the wall time when the value
  arrived, and the bpm. A pause and get ready count too; the read range
  cuts what does not belong. Two values at the same millisecond keep the
  first. A value for a deleted session is dropped. A failed write is
  dropped and the run goes on. Values queued but not written when the
  process dies are lost.
- A Replace import and a reset first stop the live run, so its link
  sends nothing more. Then every value received so far is written, and
  only then does the import or reset run. A failed import or reset keeps
  those values. A single delete and a Merge import do not stop the run.
  A value that a run still sends after its session was deleted is
  dropped; when a later import brings back a session with the same id,
  it is stored under that id at its real time.
- The heart rate fill reads these values by time, of any session, next
  to Health Connect (see Heart rate). They go with their session's
  delete, a Replace import, and a reset. They are not in the backup:
  the session's `session_hr` row, which is, holds the 5 second buckets.
- Nothing else from the link, the trace included, goes into Room, a
  timer snapshot, a session, the cardio form, a backup, a log, or Health
  Connect.

## Heart rate

The app reads the band's heart rate from Health Connect, and the band
values it stored itself during a timer run (`band_hr`), for the time range
of each workout. It reads only, writes only `session_hr`, and never writes a
column the owner can type into. A typed value shows where it exists; a
measured value shows only where the typed one is empty. No data is better
than wrong data. An uncertain time gives no range. A thin read gives no
workout summary.

### Automatic heart rate sync

Open Settings → Heart rate data → Automatic sync. Read the explanation
and choose Turn on. In Android Accessibility, enable Khon Fitness heart
rate sync. Return to Khon and allow Health Connect to read heart rate.
Allow background checks if your phone offers them. Android controls these
permissions. You can use either source on its own.

Khon checks finished swims and gym sessions from the last 30 days when
you save a workout or open the app. This includes workouts whose first
week of automatic retries ended without readings. If you allow background
access, Khon requests a local check every 30 minutes. Android sets the
exact time. A background check never opens another app.

When readings are missing and the phone is unlocked, Khon can open
Mi Fitness from Khon or use Mi Fitness while it is on screen. It looks
for the Heart rate tile, selects the workout date and taps the daily
chart. The scan runs visibly. Leave Mi Fitness to stop it. Khon returns
to its own screen after a successful visit that it started. It can check
up to three workout periods per visit. It defers other checks and retries
missing data on later visits.

The reader supports the English daily chart with month/day/year dates.
Before each tap or swipe, Khon checks the positions of Android windows.
It stops if another window covers the path. It reads screen text only
from Mi Fitness. The previous time and pulse must disappear before Khon
can accept another pair. The new pair must stay together after the tap.
Khon keeps a minute only if it falls entirely inside one workout.
If the chart shows two different pulses for one minute, Khon skips that
minute for the rest of the scan. It keeps the other verified readings.

Khon saves the time zone offset when a workout starts. For imported
workouts, Khon uses the original offset when available. For older entries,
it can check a matching Mi Fitness reading or the original Health Connect
record. This check uses existing exercise access while Khon is open.
Khon skips chart readings if it cannot confirm the offset or if the
clock changed that day. Health Connect can still supply timed readings.

Review and Heart rate data show Mi Fitness readings in a separate graph.
Tap a point or drag across the graph to see its time and pulse. The graph
uses the workout's original clock and joins only consecutive minutes.
A single reading shows its time and pulse on one line. Khon keeps earlier
readings and never estimates missing values.

Khon stores the matching readings on this phone. It sends no health data
over the network. Mi Fitness controls its own cloud settings. Khon never
changes them. Check the sync row for the latest result or lost access.
To stop automatic sync, choose Turn off. This cancels scheduled checks
and disconnects the chart reader. Saved readings stay in your history.

### Mi Fitness files

Use Settings → Heart rate data → Import Mi Fitness file to add readings
when Health Connect lacks them. Export a backup from Settings first. The
local picker accepts a UTF-8 CSV in Khon's format. A Mi Fitness TCX file
can omit heart rate. Copy only the clock minutes and values that Mi Fitness
shows. Use a separate row for the average and maximum if Mi Fitness reports
both for that workout.

```csv
sport,start,end,minute,bpm,average,maximum
swim,2025-02-10T09:01:30+05:00,2025-02-10T09:31:30+05:00,09:07,112,,
gym,2025-02-11T14:55:00+05:00,2025-02-11T16:26:00+05:00,,,128,163
```

Use one offset per workout and repeat the same start and end on each row.
The file can contain up to 128 KiB, 1,024 rows and 64 workouts. Use whole
numbers from 30 to 230 bpm. Do not supply seconds for a reading. Khon
accepts it only if the whole minute falls inside both workout intervals.

The preview requires one finished workout of the same sport. Both starts
must agree within a minute. Allow one minute at the end of a swim and
five minutes at the end of a gym session. The overlap must cover at least
90 percent of the longer interval. The extra minute used for cardio
provider reads does not extend the workout. Check both time ranges and
the list of skipped items before choosing Import.

Khon checks the preview again inside the write transaction. A changed
record cancels the import. A repeat adds only missing values. A conflict
leaves that workout alone. The file cannot add sessions or change manual
entries. Khon shows the average and maximum only if Mi Fitness supplied
them. It keeps Mi Fitness values out of the measured curve, trends, workout
averages, maximums, rounds, load and scores. A provider refresh keeps
them for the same time range. Remove
clears all heart rate data for that workout, including the import.

### Workout clocks

Clocks. A wall time counts as a clock fact only when the wall clock and
elapsed realtime moved by the same amount since the anchor, within 2 s. A
gym session takes its anchor at Start. A set check stamps `checkedAt` only
in an unfinished session with clocks in step; else the set is done without
a stamp. A second check keeps the first stamp. Every path that makes a set
pending or skipped clears it.

The range is stored once, by the code that saw the workout:

- Gym Finish, with at least one stamp and clocks in step: from the start
  to the last stamp plus 5 minutes, at most the finish time.
- The timer commit of a trusted cardio run.
- The band's own start and end for an imported cardio session.
- "Use this time range": the owner confirms the start and finish of a
  finished gym session without a range, 10 minutes to 4 hours long, on
  the date of its start. The write checks that the shown times are still
  the session's.

The range a read uses needs a finished session whose date is the local
date of `timedFrom` or of its start. Gym: 10 minutes to 4 hours. App cardio
adds 60 s after `timedTo`, but never past the finish; cardio ranges are 2
minutes to 6 hours. A session moved to another date has no range.

A read takes every record that touches the range from every page. It
accepts samples inside the range with 30 to 230 bpm, and drops exact
duplicates. The stored band values are one more package,
`dev.mirzohidkhon.khonfitness.band`; at one millisecond the value of the
lower session id counts. A package is complete with 10 or more instants that
span at least half of the range. The origin is the package with the most
accepted samples among the complete ones, or among all when none is
complete, and only its samples count, one per instant. The read is complete
when its origin is. Complete gives `filled`. Else the row is `waiting` while
the range ended 7 days ago or less, then `none`. A missing Health Connect, a
missing heart rate permission, or another Health Connect error gives the
band values alone, and only when they are complete and the session has no
`filled` row yet: then the row is `filled`. When they are not complete, when
a `filled` row exists, without band values, or when the band values cannot
be read, the read writes nothing and does not count as a try.

The app gives each heart rate source call 15 seconds after it acquires
the read lock. A timeout keeps the saved readings and lets the next
workout proceed. A provider cancellation also leaves the rest of the
automatic batch eligible for reads.

One runner reads, one read at a time. Gym Finish, cardio Save, and the app
coming to the foreground (at most once per 10 minutes of elapsed time) ask
it to run; none of them waits. A pass first deletes each row that is not
off and no longer matches its session's range. Then it reads each session
whose range ended in the last 30 days and that has no row or a waiting row.
It never reads off or none. A result is written only when, in its
transaction, the session still exists, no import or reset ran since the
read began, the range is unchanged, and the row is the one the read started
from.

Opening a saved swim in Review asks for a fresh read of that swim if
its data is missing or incomplete. This includes older swims after the
automatic retries stop. The app skips removed data and complete readings.
For swims and gym sessions, an automatic read keeps the saved points
when an incomplete result loses samples or conflicts with saved values.
A complete recording can arrive later. If it changes the source, omits
points or gives different values, Khon keeps the previous recording under
Earlier readings in Heart rate data. Only the complete recording supplies
the average, maximum and interval results. Remove clears both recordings
and any Mi Fitness readings for the workout.

Reread reads one session now, at any age and from any state. A filled row
from the band stays when the new read is not filled: after a restored
backup the band values are gone, and the row holds the only copy. Remove
turns the row off with no samples and no values, and no pass reads it
again; the band values stay, so a reread can fill it again.

The average of a work round is computed when shown, from the buckets of a
filled row inside the round's times, when 2 or more buckets fall inside.

What the screens show comes from one rule, `hrFacts`, and no screen reads a
row directly. A row for another range than the session's current one shows
nothing. The maximum is always the measured one.

- Swim reviews show time, distance and pace once in the workout details.
  Review uses the lap count and pool length when the swim has no saved distance.
- Review shows "avg 128 · max 164 bpm" in the header, or only the
  value that exists, or no line. A screen reader hears "average 128,
  maximum 164 beats per minute". The line follows the session and its row,
  so a read that lands while Review is open shows up.
- Review's average heart rate row and its rounds, and the cardio type
  screen's two heart rate charts, show the measured value where the typed
  one is empty.
- The cardio form shows the measured average, and each round's measured
  average, as the placeholder of an empty field. Save writes only what the
  owner typed.
- Settings has a "Heart rate data" row. Its screen lists the finished
  sessions of the last 30 days and older sessions with Mi Fitness data.
  It shows the latest session first, with the name over the date and
  the state on the right ("avg 128 · max 164", "Partial data", "No
  readings", "Removed", "Not read", "No time range"). A tap opens a sheet with
  the facts of the read: the range as clock times, readings read and used,
  first and last reading, the longest gap, each work round's average, the
  source app and other apps seen, average and maximum. A fact without a
  value is left out.
  The screen shows what the band sent: the list's average, the sheet's
  round rows, and its "Average" row are measured values, also when the
  owner typed one.
- The sheet has "Read again" (not without a range) and "Remove" (only
  while a row that is not off exists; it asks first). After "Read again"
  the rows show the latest facts. "Partial data" means the app has some
  usable readings but too few or too short a span for a summary.
  "No readings" means none matched. The sheet explains how to retry after
  sync. Only an active request shows "Reading heart rate…".
  A read that fails shows one line: "Khon could not read
  its stored band heart rate" when the stored band values could not be
  read, else "Health Connect did not answer". The line belongs to the open sheet, its range, and the row it
  showed at the tap. Remove, "Use this time range", a range change (also
  one that goes back), a new row, a closed sheet, a rotation, or leaving
  the screen clears it. Remove, a closed sheet,
  and leaving the screen also stop the read. A
  second tap while a read runs does nothing. A session deleted meanwhile
  closes the sheet.
- A finished gym session without a range that "Use this time range"
  accepts shows its start and finish as clock times and that action.
- Without Health Connect or without the heart rate permission, the screen
  shows the Import screen's card for that case. It asks only for heart
  rate. Granting access starts a new pass.

Review of a finished session with a range shows its heart rate as one
picture. A stale or removed row shows nothing. For swims, Review labels
incomplete readings "Partial heart rate" and shows the available points.
These readings do not count toward scores, load or the measured maximum.
If the swim has no readings, Review shows the read status.
With a filled row, a chart sits under the header
figures: the buckets as a curve, cut where two neighbors are more than 60 s
apart (a lone bucket is a dot), a tick at the bottom at each set check
inside the range (gym), and a band behind each timed round (cardio). Nothing
is drawn between buckets. A gym session with 2 or more checks inside the
range also gets "Sets in order" after its exercises: each checked set in
time order, with the clock time of its check, the time since the check
before, and the highest bucket from that check to its own when 2 or more
buckets fall in between. The group shows without heart rate too, then with
no bpm. An unfinished session or one without a range shows neither.

The maximum heart rate is a setting, a whole number from 100 to 230 bpm,
empty by default. It sits in the Health group of Settings as "Maximum heart
rate" with the typed value on the right ("186 bpm"). Without a typed value
the row shows the measured one in muted ("183 bpm"). That is the highest
maximum of the filled reads of sessions that finished in the last 365 days.
With neither, the row says "Not set". A tap opens a sheet with one number
field and Save. Save is off for a value outside 100 to 230, and an empty
field removes the typed value. The setting lives in DataStore next to the
other app settings, so a backup does not carry it. Reset removes it.

The app uses the typed maximum, else the measured one. With no maximum,
none of the figures below show. Each figure counts the 5-second buckets of
a filled read and nothing else. A bucket stands for 5 s, and a gap adds no
time. An offset counts once: when a row holds two samples with one offset,
the first stored one is the bucket and the later one is dropped. The load,
the cardio figures, the Review picture and the round averages all read the
buckets this way.

- Hard line: 85 % of the maximum, rounded up. A maximum of 186 gives 159
  bpm. The time at or above it is the bucket count times 5 s.
- Zone: from 60 % of the maximum rounded up to 70 % rounded down, both
  ends inside. A maximum of 186 gives 112 to 130 bpm. The shares below, in
  and above the zone are rounded half up. When the three do not sum to 100,
  the part with the largest remainder takes the step. On a tie the order is
  below, in, above, so 1, 1 and 1 buckets give 34, 33 and 33.
- Round peak: the highest bucket inside the round's `[startedAt,
  endedAt)`. It needs 2 or more buckets there.
- Round drop: the round's last bucket minus the lowest bucket of the rest
  after it. The rest runs from `endedAt` to the next round's `startedAt`,
  or to the range end after the last round. The drop needs a peak and 2 or
  more buckets in the rest. A negative drop shows as it is.
- A round without both times, or one that starts outside the range, has no
  figures. The app's timer stores both times of a round or none, and
  each round starts at or after the end of the round before it. When a
  round has one time only, an end that is not after its start, or a start
  before the end of an earlier round (a changed backup file), no round of
  that session has figures.

Review of a finished cardio session with a filled read adds a "Heart rate"
group after its rounds, or after its figures when it has no rounds. A
high-intensity exercise gets "At or above 159 bpm" with the time ("11:35").
A low-intensity one gets "Below 112 bpm", "112 to 130 bpm" and "Above 130
bpm" with their percents. Moderate intensity gets neither. Each round with
a peak adds "Round 1" with "peak 168 · drop 41". The rows are not
tappable. They speak in full words: "At or above 159 beats per minute, 11
minutes 35 seconds", "Round 1, peak 168, drop 41 beats per minute". They
follow the setting and the read while Review is open.

The cardio type screen adds "At or above 85 %", minutes per session of its
high-intensity exercises, and "In zone", the percent per session of its
low-intensity ones. Each point uses today's maximum, and a chart needs 2
points.

A finished session with a filled read has a load: weighted minutes. Each
bucket stands for 5 s and gets a weight from its bpm against the maximum,
compared as whole numbers (`bpm * 100` against `maximum * percent`):
below 50 % gives 0, 50 % gives 1, 60 % gives 2, 70 % gives 3, 80 % gives 4,
and 90 % and over gives 5. The load is the sum of weight times 5 s, over 60,
rounded half up. With a maximum of 200, one minute at 180 bpm is a load of
5. A gap adds nothing. A session without a filled read, or with no maximum,
has no load, which is not a load of 0. A day's load is the sum of its
sessions' loads, held at 2,147,483,647 when the sum is larger, and a
week's load is the sum of its days with a load, with no upper limit. The
color step of a day compares its load with the highest day of the 52
weeks: up to a quarter is step 1, up to a half step 2, up to three
quarters step 3, and above that step 4. When the highest day is 0, every
day with a load is step 1. The app computes loads when it shows them and
stores none.

## Nights

The app reads the band's sleep sessions from Health Connect and shows the
night before each day next to the training. It shows facts only: no score,
no verdict word, no color that judges a night, no advice, no target, no
notification. It asks for the sleep permission on its own, apart from the
Import permissions.

The rules, in short:

- A night belongs to day D when the middle of its session falls between
  18:00 of D-1 and 12:00 of D, local time. A session with its middle from
  12:00 to 18:00 is a nap and counts for no night.
- Asleep time is the session time minus its awake stages. Two sessions of
  one app in one night count shared time once. When two apps wrote the same
  night, the app with more asleep time wins; the app never adds them.
- A session longer than 24 hours, and a night under one minute, count for
  nothing.
- Lengths read "7 h 05 m", or "45 m" under an hour.

Nights are not stored in the app and not in the backup. The app reads the
last 1,100 days again after each start and at most every 5 minutes after a
good read. The 1,100 days are the range the app asks for. Health
Connect gives an app the records from 30 days before the app's first Health
Connect permission on, so the nights start there and grow.

The nights show in three places:

- **Log.** Each day of the week gets one muted line under its last row and
  its stretch lines: "Night 7 h 05 m · 23:10 – 06:15". A day from the first
  night up to today without a night reads "No night data". Days before the
  first night and later days have no line. Without access, before the first
  read, or after a failed read with no nights loaded before, the Log has no
  night line at all. A failed read after a good one keeps the nights that
  were loaded.
- **Nights screen.** The row "Nights" on Progress, under "Compare two
  periods", opens it. Without Health Connect, with an old Health Connect, or
  without the sleep permission, it shows the same card as Heart rate data,
  and Allow asks for the sleep permission only. A failed read shows "Could
  not read Health Connect" with "Try again". With no night at all it reads
  "No night data. Health Connect has no sleep sessions." With nights it
  shows the average and the shortest of the 14 days that end today, a bar
  per night with a dot per finished session of that day (two at most), and
  "Night before a session · last 8 weeks": the average night per session
  title with its count.
- **Review and Compare.** Review shows "Night before" and "Asleep" after the
  heart picture when the session's day has a night. Compare shows the group
  "Nights" ("Sleep per night", "Nights with data") when either period has a
  night.

## Day plan

The weekly template fills future weeks. Today's Change writes a one-day
change for today only. History shows the plan but does not change it.
Template edits apply from today on and never touch past days or dates with
an override, so a past week keeps its planned count. The week plan screen
says "Each weekday repeats every week. To change one day only, use Change on
Today."

## Backup

Settings has Export and Import. Export writes one JSON file through the share
sheet. Import offers replace or merge, and writes in one transaction. After
an import exactly one program is active when any exists: merge keeps this
phone's active program; replace takes the backup's first active program in
list order, or the first program when none is active.

Routines keep at most one active, chosen before the import writes anything.
A merge onto a phone that has routines keeps this phone's active routine and
clears the mark on imported ones; when no routine is active on the phone, none
is active afterwards. A replace, or a merge onto a phone with no routine,
keeps the backup's first active routine by sortOrder, or none. A built-in
routine that the import seeds is never active. Every import also repairs three things in the
same transaction. It deletes routine rows whose routine or stretch is missing.
It creates the eating-window settings row with defaults when neither the
backup nor the phone has one. It writes the backup's stretch sessions over the
phone's, the one case where a recorded session changes. After an import, a
restore or a reset, the app re-arms the window alarms and redraws the widgets.

The clock columns and the heart rate rows travel in the file. A file from
before them imports as before, and its sessions have no range. No import
takes `startedElapsed` from a file: an anchor holds only on the phone and
the boot that took it. Each heart rate row is decoded and checked by
itself, and a bad one never fails the preview or the import. A row is
taken only when its session exists after the import, its range is not
empty, its state is one of the four, every sample lies inside the range
with 30 to 230 bpm, a filled row has samples and values in that range, and
an off row has neither. Of two rows for one session the last wins.

Room version 7 adds a nullable `miFitness` field to `session_hr`. Old
backups omit this field. Restore checks its sport, time range, summary
and every minute. If this part is invalid, Khon keeps the other valid
readings in the row.

Room version 8 adds an optional `earlier` field to `session_hr`. The
upgrade leaves existing measurements alone. Each earlier recording stores
its source and its five second readings for the same workout period.
Restore skips invalid earlier recordings and keeps valid ones.

Replace takes the file's rows. Merge keeps the local unit: a session, set,
or round that exists on the phone keeps its own range, anchor, run numbers,
linked ids, stamp, round times, and heart rate row. A new one takes the
file's values with its row. Then, in the same transaction, a session whose
start, finish, kind, or exercise changed loses its range, anchor, and round
times, and a set that is not done loses its stamp.

## Update

Settings has Check for update, and Today checks once on open and shows an
"Update to <tag>" row when a newer release is out. It reads the latest GitHub
release, compares the version, downloads the APK, and hands it to the package
installer. Install over the old build with no uninstall. Needs
REQUEST_INSTALL_PACKAGES.

## Stretching (phase 3)

Today shows the active stretch routine and its duration. A green check
marks a routine completed today. Tap the routine to see the first stretch,
its side and a moving 3D guide. Preview playback leaves the exercise
clock at zero. Tap Start to begin a three-second countdown.
The same viewer stays on screen during preparation, exercise and pauses.
Drag to turn the model, pinch to zoom or double-tap to reset the view.
The app stores the nine animations and their instructions locally.
Each stretch and side change waits for the user to start the next one.
Skip moves to the next stretch or side; Back returns to the one before
with its timer reset, waiting for Start, and takes back its done or
skipped count (off on the first). The player leaves once, and only while
it is on top: its end, its delayed close, Stop and system Back never pop
the screen under it. The routine's length reads "9 stretches · 10 min"
("1 stretch") on Today and Plan.
Held poses stay still; repeated movements follow the timer and freeze on pause. Same audio engine and lock-screen
notification as the interval timer. The end writes a session and returns to
Today. Plan lists the routines (one active) and has a Stretches row in its Library: a stretch
library. The editor uses the same 3D guide as the routine. New custom
stretches start without a guide. Choose a matching movement to add one.
A missing guide leaves the timer controls available.

Routines and their rows sort by sortOrder, then id. A new routine goes after
the highest sortOrder. Turning a routine on makes it the only active one;
turning it off leaves none active, and then Today falls back to the first
routine and the widget shows no routine. A stretch can be deleted only when it
is not built in and no routine row uses it at the moment Delete runs. Deleting
a routine deletes its rows and keeps its stretch sessions, which hold the
routine name and totals.

A run's session is written once per session id, and a second write of the same
id changes nothing. A run that finishes in the live service after its routine
was deleted still records one session with the name it started with. Two
limits are accepted. First, a session deleted from History, by a replace or by
a reset comes back if a stale timer snapshot of the same run is recorded
again; the timer clears its snapshot after it records, so only such a replay
can do this. Second, a snapshot restored after process death is dropped when
its routine was deleted meanwhile, and that run records no session.

## Eating window (phase 3)

Fixed daily hours, for example 12:00 to 20:00. The state is open inside the
hours, or after an open-early tap, and closed after a close-late tap. Today
shows the state and the time left. A small home-screen widget shows the same.
Exact alarms at the boundaries refresh the widget and post the reminders.
Each setting writes only its own column. An opening or closing time that
would leave the hours shorter than one hour, or cross midnight, is refused.
History shows one cell per day, filled when the window was kept.
History counts from the day the window was first turned on. The app keeps
that date in DataStore (key `window_since`), not in the database and not in
the backup. Turning the window off and on keeps the first date. Without a
stored date (an existing user, or after an import or a reset) the start is
the earliest window day, else today, and the app stores it once. Days
before the start are grey and not counted. Until one day has settled the
summary reads "Tracking since Nov 3." instead of "0 of 0 days".

## Out of scope

Gym rest countdown, progression schemes, plate math, iOS, sync, accounts,
light theme, other languages, structured cardio import of laps.
