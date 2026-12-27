# Icons

One family of line icons, drawn for this app. Every icon is drawn from its idea, never from the path of a library. Where a sign has only one sensible form (plus, check, arrow, a branch) it stays plain, in our proportions.

It belongs to Geist and to the wave: calm curves, a little open, exact. A line that can stay open does: the sheet behind another, the tray, the box an arrow leaves. Something that swings has the swing of the wave (Polish, Writing help, New title, Picture, Project sign).

## Rules

- **Grid** 24. The line's middle stays between 3.4 and 21.25, most of it between 4 and 20.
- **Line** 1.7, round ends, round joins. One width in one icon. Below 18 dp `iconLine` makes it a little stronger, so that it is never thinner than 1.25 dp. Leave `stroke` out.
- **Sizes that look the same**: circle 16 across, square 14.5, wide 16 by 12.5, tall 12.5 by 16.
- **Corners** run into their sides a little earlier than a circle does, as the app's `Squircle`. Square 4, wide 3.6, tall 3.4, a small box 2 to 3. The point of an arrow and of a chevron has 0.7 to 0.8, so that it is soft but still a point.
- **Angles**: upright, level and 45 degrees. Arrow heads are 90 degrees wide. Path and Slash lean as writing does.
- **Gaps**: two lines that do not touch keep 2.9 from middle to middle, 1.2 of air. A crossed out sign runs from the upper left to the lower right, and the picture keeps that gap on the upper side of the line only.
- **Filled** is nothing but points: 2.5 across, 2.9 in More, 3.4 where the point is the meaning (Issue, Unread, Now).
- **A second sign** (plus, check, cross, clock) stands to the right and takes the place of what it covers. It never lies on a line.
- **Direction**: what points along the line of reading is marked `rtl=True` and turns round by itself. A check, a clock, a circle arrow that means time in general, the terminal and code do not.

## Told apart

| | |
| --- | --- |
| Settle | a check over an open tray. Reopen is the arrow out of it |
| Archive | a closed box with its lid |
| Done | the check alone. Select has the ring |
| Read | an open letter. Unread is closed and has the point |
| Changes | plus over minus in a tile. Git is the branch |
| Pictures, Photos | the pictures of a chat, one before the others; those of the phone, with the second to the side |
| Queue, Send when done, Send right away, Send later | the line of those that wait; the arrow with a check, with speed, with a clock |
| What the agent may do | one shield: a question, plus over minus, a check, crossed out |

No sparkles, no stars, no wand.

## Movement

`MovingIcon` plays one short movement, after a touch or when the thing is done. It says what happens: the lid lifts, the pin goes in, the check is drawn. What would only decorate stands still. The table is `Moves`.

- 200 to 450 ms on a spring, small, once. Nothing moves when a menu opens.
- Every step is read while drawing. Nothing is composed for it, and the line keeps its width.
- One sign becomes another (copy and check, play and pause) by going back into the pen and being drawn anew. That can be turned round half way.
- Only what really goes on goes on moving: `busy`, for loading, reading aloud and listening. It finishes its round.
- With animations off everything stands at its end.

## Drawing one

1. Add it to `tools/icons/drawings.py`, from the shapes that are there. What moves by itself gets a name of its own.
2. `python3 -I tools/icons/sheet.py <folder> Name Neighbour …` writes `page.html` with the icon large and at 24, 20 and 17, on dark and on light. Look at it beside the signs it will stand next to in a menu, not alone.
3. `python3 -I tools/icons/write.py` writes `Icons.kt` and `Pieces.kt`. With `--check` it only says what is out of date or leaves the grid.

## The mark

Three threads come down side by side, turn, and leave as one wave, which is also a V. `tools/logo/gather.py` holds the drawing, `tools/logo/write.py` writes every file from it: the launcher icon in color and in one color, the splash screen by day and by night, the sign of a notification, and the edges the opening is drawn from (`MarkShape`). With `--check` it says what is out of date or leaves the safe zone.

- All of it is one line, the spine, and distances from it. The spine is two cubics that meet level at the bottom and bend equally there, with a radius of 2.75 on a grid of 24.
- A thread is 1.8 and the air between two is 1.25. On a launcher icon of 48 dp that is 2.5 and 1.7 dp.
- What was corrected for the eye:
  - The air narrows to three quarters on its way up, or it would seem to widen where the threads bend. It ends in half a circle, never in a point: a point closes when it is small and stings when it is large.
  - The two gaps do not end at the same height. The outer one ends sooner, so that both ends lie across the stream.
  - The inside turns on a circle of 0.5 and not in a corner.
  - The stream is 4.9 wide and not the 5.4 of three threads, since a solid shape looks heavier than lines.
  - It ends 0.4 above the threads. A curve that ends at their height looks lower.
  - The threads are cut level and the stream upright, on the box the mark fills.
  - On an icon its middle lies between the middle of its weight and that of the circle round it.
- For 24 dp and below there is a drawing of its own with two threads: 2.25 thick with 1.97 of air. Three would need gaps finer than a point of a plain screen.
- It never turns round where people read from the right.
- The small waves of projects and threads are no logo and have nothing to do with it.
