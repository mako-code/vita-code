# Pets that grow

The rules are in `protocol/.../play`, pure and without Android. `GrowthStore` in `core/ui/play/grow` keeps the one state there is, and `GrowthWords` has the words. `BalanceTest` plays the people below and fails when the balance is lost.

## What counts

The person, not the machines. A deed counts once, by its key, wherever it is seen again.

| Deed | Experience on one day | Told by |
| --- | --- | --- |
| A message | 30 for the first, 10 for the next four, 6 for the next ten, 3 for the next fifteen | the outbox, when a computer has it, with the time it was written. The thread list, for what was written at a computer |
| A request or question answered | 8 for the first, 2 for the next four | the answer going out, from a card, a notification or the message box |
| A finished turn read | 8 for the first, 2 for the next two | the open chat, once the end was in sight for four seconds and nobody had looked at the turn before |
| A pull request merged | 20, twice | the request to merge, also when it waits for its checks |
| A review given | 20, twice | the review going out |
| Care for the pet | 5, twice | the pet |
| A wish fulfilled | 10, three times | the deeds it asks for |
| All of it | 300 at the most | |

Settling and snoozing bring no experience. They count for wishes and achievements.

- Messages within 20 seconds are one, and the same words again are none.
- After a day off, the first 100 of the next day count one and a half times. Nothing is ever taken away.
- Achievements stop counting at the most a healthy day has: 30 messages, 10 results, 10 answers.
- Level n+1 needs 30 + 30·n more than level n, up to 50. Experience goes to the pet that is out.

## What never counts

Tokens, turns, how long agents run, what agents, schedules, guests, helpers and the app itself write, and how many computers or accounts there are. Without a pet nothing is counted, followed or written.

## What is written at a computer

T3 tells for each thread when a person last wrote in it (`latestUserAuthoredMessageAt`), without agents and schedules, so that counts too. It is a time without an id, and only the newest one:

- Of several messages in one thread while the phone was away, one counts.
- For an hour after this phone wrote in a thread, what the list says about that thread is taken for the phone's own message, since a computer can give a message a new time when its turn comes.
- Nothing older than two days counts, and nothing from before a pet was out.

## Days and clocks

A day is over with the first deed of the next one and never opens again, so an earlier date or time zone brings nothing. A later date is checked against how long the phone has been on: if the clock was moved, a new day begins only after 24 real hours. Travelling east can begin a day early, once. Restarting the phone hides a moved clock. That is accepted: it costs a restart for each day, and those days are then missing when they really come.

## The balance

180 days, by `BalanceTest`. "Three times the agents" is the same person with as many messages, but three times as many results and requests.

| Person | Days there | Experience on such a day | Level at the end | Day of level 5, 10, 20, 30 | Ahead with three times the agents |
| --- | --- | --- | --- | --- | --- |
| Once a week | 26 | 165 | 16 | 17, 66, –, – | 5.1 % |
| A few messages a day | 159 | 94 | 31 | 5, 19, 71, 166 | 9.7 % |
| An ordinary day, most weekdays | 140 | 167 | 39 | 3, 12, 49, 108 | 1.9 % |
| A heavy day, most weekdays | 141 | 289 | 50 | 2, 8, 28, 59 | none |
| The heavy one with five accounts on three computers, and half as many messages again | 137 | 298 | 50 | 2, 8, 26, 59 | none |
| Cheats: 400 one-letter messages a day, 21 seconds apart, the date set on after every thirty | 180 | 197 | 48 | 3, 9, 32, 71 | – |

The first five columns are one run, the last one is the mean of 20. Over 20 runs the heavy person with five accounts is 2.8 % ahead of the one with a single account. An ordinary day here is 6 to 14 messages, 3 to 7 results and 2 to 5 requests.

Somebody who does an ordinary day every day gets about 155 and reaches level 5 on day 3, 10 on day 11, 20 on day 42, 30 on day 90 and 50 on day 247.

The people are made up. The test shows how the rules treat them, not how anybody really works.

## Numbers that were moved

- **Answers were 4, ten times, and results 3, ten times.** Both come from agents, so whoever had three times as many was 20 to 25 % ahead with the same hands. Now the first one of a day is worth most, and that is at most 10 %.
- **A wish was 15.** With 10, the ordinary day of the test comes to about the 150 that were meant.

## What is kept

The settings remember in which form each pet was last seen in its room (`playSeenForms`).

`growth.json`: counts, days, and short sums of the last keys of each deed. Never a word, a title or an address. Ids and counts are saved by name, so none may be renamed. It is a plain file and not in the vault, so it needs no key store. A file that is there and cannot be read now is tried again, and nothing is written until then. What somebody does meanwhile is added to what was saved. A damaged one is put aside as `growth.json.unread.<time>`. A phone that is full ends nothing, and the newest is written once there is room. `GrowthKeptTest` holds that.

## Care and progress

Three wishes are drawn per day. One is for the pet. The other two can supply the treats for it. Until the first wish comes true the pet asks for a stroke. Later wishes can use a way of working already seen on this phone. Each of the 40 finds can come home through daily visits. When all the common finds have arrived, a rare one can come even without a day away.

The album keeps every earned step and its original date, including old calendar milestones. Open goals run from the first message and the first stroke to a year together. `Badges.album` includes the older steps a person has already reached. New awards come from `Badges.all`. The 0.12.1 care total already includes earlier activities, so only obsolete scores and subtype counts are cleared. A wish already drawn for the day can still be granted by looking after the pet.

## Adding something

An achievement, a find, a wish or something to wear is a line in its registry and a line in `strings_growth.xml` for each language. `GrowthWordsTest` fails without the words. A wish that needs something says so with `needs`, and is only made to somebody who has done that before.

## What the room shows

The room in the settings (`PlayPage`) says what no picture can: how much is missing to the next level, what today has brought, and at which level the pet grows again. A form has no name and no number anywhere. The pet itself shows it. One that came since the room was open last grows there before its owner's eyes, once and in two seconds (`rememberForm`).

Every gain is a movement there (`Ascent`): the light under the pet goes to its new place and the figures roll. A level is one movement of about a second and a half (`Climb`). The light runs the last piece to the end, a shine goes along the whole line once and leaves it quiet, and behind it the light sets out anew. The figures and a new form come when the light has reached the end. Several levels at once are one moment. A level has one moment, wherever it is seen first: what the room has shown is not said on the message box, nor grown there again, and the other way round (`CarePrefs.told`, `CarePrefs.forms`). So a level that nobody was told of has its moment when the room is opened next. Otherwise the figures say at once how it is, and only the light goes on from where it stood (`SeenTotals`). Achievements count as told once their page was open. There is no confetti, and the pet is glad on its seat (`Mood.sits`), because what is below its seat is drawn for an edge that hides it. `ClimbTest` and `RoomLevelTest` look at every frame.

The achievements begin with the three nearest (`Growth.nearest`) and the three latest (`Growth.latest`). All others lie folded in their families. A hidden one is never among the nearest.

The wardrobe offers what has come with the highest level of any pet and suits the one that is out, each thing shown on it, and below that the next one with its level. Something new comes at least every third level, none together with a new form. Glasses have a place of their own, so that they go with a hat.

`LevelMoment` says in one line what is new: the level, that the pet has grown, and the achievement by its name, or how many there are. In a narrow gap it says less. What it leaves out stands in the room and is not counted.

## When nobody sees it

`rememberPetLife` gives a pet its frames only while its page is in front, uncovered, on the tab that is shown and in a started app, and while it is not behind the edge. Otherwise it does not stir at all, so nothing else has to stop it. A pet that moves is drawn by the window, and tells `Below` so (`stay`): the wave comes back into the window at once and goes under it again when the pet rests. The light of the first start and of the tour does the same. `PetBelowTest` holds that.

## How a look is drawn

`Look(stage, wear)` goes to whoever draws a pet: `PetPicture`, `PetPen`, `DrawScope.pet`. `PetTodayTest` compares `Look.Young` with the reviewed drawings in light and dark. A pet grows inside its own drawing by `first`, `second` and `third`, each from 0 to 1, so that a form between two of them is a pet that is just growing.

What is worn on the head, at the neck and on the back is drawn by the pet at its own place (`head`, `lens`, `neck`, `back`, `cape`), in the middle of its movement, and goes along with it. What lies on the edge does not move. The table `Fits` in `Wear.kt` says what suits which pet. `Pet.suits` answers that for the wardrobe, and whatever does not suit is not drawn.

A grown or dressed pet needs more room than a young one. Whoever finds it a seat asks `Pet.room(look)` and not the pet's own numbers. Nothing is higher than 48 dp. `FindPicture` and `WearPicture` show a find or something to wear by itself. `LooksTest` measures all of it.

## On the message box

- The pet sits over the buttons at the trailing edge of the composer. As messages and tool calls change, it can peek or duck to make room. Its horizontal position stays fixed unless the composer changes size or the pet deliberately walks.
- The seat, the place for a finger and the room above the edge come from `Pet.room(look)`. `SceneTest` measures every look in all that it does there against the free place, from 320 dp on and from right to left, and `PlayGrownTest` compares pictures of a real conversation.
- What is worn runs along with the pet. What lies or stands on the edge stays at its seat.
- A habit that needs more height than is free is left out, and what flies around a pet comes only where nothing is above the edge.
- The form it was last seen in is kept (`CarePrefs.forms`). It grows into the one it has reached on the edge, in two seconds (`Grows`), once nobody writes. Whoever begins to write then sees it done at once.
- What it brings home comes up from behind the edge as one with the pet, at its pace (`Homecoming`), and lies as large as it is from the start.
- A find is carried home once a day, and only after four hours in which no pet was on screen (`Visit`). Growth decides whether there is one. With words above the edge the pet walks low.
- Every stroke of at least 0.7 s and every treat count as care. Strokes with less than 0.8 s between them are one, and the time is the clock's, so that they count without animations too.
- `Modifier.petted` handles a hand on the pet in chat and in its room. `PetTarget` samples the drawn pose only on the initial touch. Its patch extends 5 dp around the finger and ends at the edge of the field. A scroll can start on the pet.
- Each pet has three acts for single taps. Mood, form and clothes affect which comes first. The third tap in a row starts a fourth act when the taps are at most 360 ms apart. Further taps in that burst let it finish. A sleeping pet wakes on contact. The wait for sleep starts again at each tap and when the hand leaves. The pet keeps showing what the agent is doing. With motion off, each answer has its own still pose.
- A hold starts at the system long press delay. Its first tick and two softer pulses use the same haptics setting as stroking. Speed, height and position affect the pose, and the longer a hand stays the more the pet relaxes. On release the pet lifts its head, opens its wings or flicks its tail before settling.
- A screen reader offers Tap and Pet. The room remains in Pets and celebrations and has a treat button. A wish fulfilled in the room adds its treat immediately.
- `Parts` keeps a spring for each moving part. Each cue gives it time to rise, hold and return. A new act can redirect it mid-flight. Only moving parts are stepped. Each of the 84 acts has its own timing and a pose for when motion is off.
- `Pen` keeps its shaders where they are and moves the canvas, because the system makes a shader anew that is moved. `FrameCostTest` holds a frame to nothing made anew.

## How a pet gets along the edge

Whoever sends a pet somewhere calls `Mood.heads(to, most, seconds)` in each frame. The body follows on `Way`: it gathers itself, sets off, brakes, and is not off the other way before it has turned. All pets are equally fast (`WayTest`).

- **Steps follow from the way, not from the clock.** `Gait`, a line for each pet in `Nature.kt`, says how long a cycle of steps is in a walk and in a run, where the feet stand and when each comes down. A foot that is down stays where it is on the bar until the body has gone past it. One that is pulled too far, in a sharp turn for example, takes a quick step of its own. After the stop the feet take the steps that are left. `WayTest` holds all of that at four speeds.
- **From sitting to going** a drawing passes by `Mood.go`, from 0 to 1. `fast` is how much of it is a run, `step` where in the cycle it is, `foot(i)` and `lift(i)` where the feet are. At `go` 0 nothing of it is drawn, so a pet at rest is the one there always was.
- **Turning round** the head goes first, then the body, then the tail (`head`, `body`, `tail`, each 1 when it looks the way it is drawn). At `body` 0 the pet is seen from the front, and there its picture is mirrored. So what is drawn then has to lie evenly around the seat, and be round and not thin. `Move.kt` has what that needs: `round`, `sided`, `hip`, `leg`. The hedgehog rolls up for it, the snail goes into its shell, the otter and the whale go under. Pets that never turn (`turns` is false) lean by `heading` and `wind`.
- Those that have no legs find an honest way: the lighthouse lifts its rock and hurries off on two short legs, the sprig runs on its roots, the lantern swings over its foot, the wave goes as a wave.
- On the run a pet may be higher than at rest, by `rises` of the room it has when it jumps. `Pet.running` tells that to whoever finds it a place.

`MoveStrips` draws every pet as it sets off, runs, turns, stops and walks, sixty pictures a second: `VITA_MOVES=soot VITA_PICTURES=build/pictures ./gradlew :core:testDebugUnitTest --tests '*MoveStrips*'`, or `all`, and with `VITA_FILMS=1` each picture by itself.
