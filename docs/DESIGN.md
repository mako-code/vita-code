# Design

Every screen should be calm and exact. That comes from leaving things out, not from more effects.

## Three ideas

1. **One bar does everything.** Reading is above, doing is below, in one card at the bottom that never leaves. It takes the form the page needs: a small capsule with the place and the plus, the message box, or the page's actions. The capsule takes no more room than its words, lets go of the name while somebody reads on, and grows into all the places with what is there now. The plus opens the bar itself into the message box. Opening a chat turns the capsule into the message box of that chat. A pull request has "Ask the agent", Review and Merge there. Nobody has to look for the place where things are done.
2. **The wave and the strands always measure something.** The wave is a stream of 22 fine threads in four cords that wind around each other, with light flowing along them and dust carried by it: how much the agents do. Every step a working agent takes sends one soft light through it. Effort is the same wave above the name of the level: the harder the model thinks, the higher and quicker it is and the more dust it carries, and on a level without an end a light never stops running along it. The strands are a bundle of fine lines in the colors of the wave. Connect: the live line between phone and computer, its speed the real delay. Dictation: the voice, as a small wave. Pulling to refresh: the wave rises with the pull, and a light runs along its crest while the answer is on its way. Where there is no wave, a straight line does both. Usage has one curve in the place of the wave, which comes out of its line: what is left of the account the sentence is about, then dots to where it leads at this pace, in a soft light as wide as that is unsure. A ring in amber marks when it is empty. No other account is drawn beside it. If it would measure nothing, it is not there. Never behind reading text, never in the message box while an agent works.
3. **White is your choice.** One white bar glides to what is chosen or lies under the finger, and words turn dark exactly at its edge. The only other white surface on a screen is its main action. Nothing else is white, so the eye always finds both.

## The quiet rest

- Grounds: `ground` 17181B, `raised` 222428 for cards in the page, `sheet` 25272B for the bar, menus and sheets, `lifted` 2F3137 for what lies on them. Light theme with the same steps. No outlines around surfaces, no gradients, no blur, no tinted boxes. One soft shadow under what floats.
- Type: Geist. Figures 74 for the one number a page is about (time, percent), 32/38 for the sentence on top of a page, 24 page title of an object, 16 to 17 for names and reading, 14 to 15 for values and facts, 13 smallest. Tight tracking from 24 up. Weight 500 and 600 only for names.
- **A row is a name and its value.** Name left, value right in muted, tabular figures, no icon, no arrow, 48 dp, hairline between rows. The value answers the question before the row is opened. An icon appears only where a picture is faster than a word: the bar, a menu, a project's tile, file kinds.
- **Facts** stand in up to three columns with hairlines: value 16/600 over its name 13.
- Colors only with a meaning, as in docs/DESIGN.md. Teal: waits for the user, and the needle. Iris: links. Mint, rose: added, removed or failed.
- Margins: cards 12 from the side, their text at 32, text on the ground at 24. Corners: 30 the bar, menus, sheets; 26 cards; 20 to 22 what lies in them; 16 the white bar in rows.

## Four movements, and no others

- **Grow.** What opens comes out of what was touched, as one continuous surface whose lower or upper edge runs on one spring, and closes back into it. No fade-in of a finished box, no slide from nowhere.
  A page is built before it moves, so its edge uncovers words that are there. It may keep a touch waiting for a sixth of a second at most. On the way back it becomes the card again before it lands.
  What a surface held goes in the first 40 % of the way, and what it is to hold comes on the rest. Two texts never lie on each other.
- **Glide.** The white bar goes from choice to choice, stretches a little with speed, ticks per stop.
- **Roll.** Figures and short names change digit by digit, in the direction of the change.
- **Flow.** Strands sleep when nothing happens. The wave uses smooth, irregular motion. Its current speeds up and slows down without reversing. A quiet wave dims, with two thirds of the height and width and half the particles of a busy one. In Automatic mode it comes to rest after prolonged inactivity. Both effects sleep when out of view. They resume without replaying missed steps.
- **From place to place** all four go as one, on one position that everything reads (`Passage`). The wave stays and only takes on what the new place measures. The headline rolls, forwards from below, and the rest of the page goes aside by a third of the width, the way the places lie in the bar. The old page is gone half way, and only then the new one begins to show. It takes about 350 ms, and can be held by Back, turned round or sent on to a third place anywhere. Only a place that was chosen in the open bar changes the page, never a swipe on the bar: nobody can see what lies beside a name. A touch opens the bar, and so does a quick pull upwards, which chooses nothing. Held, the finger may slide on to a place and let go there.
- A row that opens a page says nothing about it: the page grows out of the row that was touched (`Touched`). A page opened from a menu, a sheet or a link has no row, and comes up over its ground.
- A finger that slides over choices (`Glide`) is always on one of them: the room between two belongs to the nearer one, the next one gets the bar only some dp beyond the border, and the bar goes back only once the finger has left them all. Nothing changes under a finger that rests.
- Words that change in place hand over (`Handover`): the old ones are gone before the new ones come.
All of them can be caught, turned around and thrown. On a 120 Hz phone, motion should require no recomposition or allocation per frame. Keep one still layer behind menus. With animations off everything stands at its end at once.

## One way for each kind of choice (this makes it intuitive)

- Two to four options: `Segments`, always visible, no page.
- Options that need a sentence are rows, each with its line below its name, folded into one row with its value (`Unfolding` in the settings). Nobody has to choose one to learn what it does. `Segments` are for what explains itself.
- What a change applies to is said before it is made: the row "Applies to" stands above whatever counts for computers, and is never empty.
- What few people need stands under "Advanced", last on its page. It unfolds in place, and by itself for whoever comes from the search.
- A number or a time: `Ruler` with rolling figures. Never a wheel, a stepper or a keyboard first. The figure can be touched to type it.
- Use `EffortSlider` for reasoning. Users can grab the thumb or tap anywhere on the track. During a drag, the label, wave and haptics follow each level. Only releasing the thumb commits the choice. Cancellation restores the starting level. Taps, keyboard commands and screen reader actions apply immediately.
- One of many: rows, the chosen one with the white bar, search on top from 12 on.
- On or off: the row itself toggles; its value rolls between On and Off. No switches.
- More to do with a thing: hold it, or its three dots. Both open the same menu. Slide and let go works everywhere. In a menu that does not fit, a new finger scrolls instead, wherever it comes down, and only the one that held it open slides over the rows (`glideTouch(inPage)`).
- Something destructive: the row asks in its own place, then Undo.
- What is taken out of a list in a sheet leaves one quiet line in its place, with Undo at its end, and then closes. Nothing is said in a bubble over the sheet. Several stand one under the other, and a sheet that has run empty stays until the last of them is over (`RemovedRow`).
- Back always undoes the last opening, along the same way.

## Parts

Icons are one family, `Icons`, drawn for the app. A screen never holds a path of its own. How they are drawn and when they move is in [ICONS.md](ICONS.md).

Screens build from `core/ui/kit` (Rows, ValueRow, ToggleRow, Facts, Segments, Figures, Ruler, TimeDial, Glide) and `core/ui/menu`.

- A menu has one order everywhere. Head: what it is about, with the value a touch would lead to. Tiles: the four things done most, always the same four for the same kind of thing, and a second line for what is in this place. Then rows: what belongs to it, what changes it, pages named by a noun. Last: stopping and deleting. Archive never stands there, since it can be taken back.
- A row of a menu has an icon at its start (`Icons`), one for each action wherever that action is. Lines stand between groups, not between rows. What is not plain from its name has a `note` below it. Grey always says why, in its note. Without a reason the row is not there. What a touch does is not in the menu.
- An icon in a menu is still. The one under a resting finger moves once, and so does the one of what was just done.
- The menu of a thread is built in one place, `core/ui/thread/ThreadMenu`, for every list and for the chat. A place adds only what no other has. The menu of a file is `core/ui/menu/FileMenu`, wherever the file is.
- A menu opens with `LocalMenus.current.open(menu, origin)`. The touched element has `Modifier.menuOrigin(origin)`, and what the head takes over from it has `Modifier.menuPart(...)`.
- A menu begins as what it grows out of and ends as that: ground, light, the tile where its stream is just then, the time. So the time and the tile in its head are the ones of the row. From there only one thing changes evenly into the other, and nothing gets brighter and darker again. `MenuWayTest` measures it.
- `Modifier.glideOver` draws its content twice. A ground or a line inside it belongs in `Modifier.beneathGlide`, or the bar draws it again in its own ink.
- A time is always chosen with `TimeDial` or `ClockDial`, also a custom snooze and the quiet hours.
- Over every list stand `SearchTools`: the field, and at its end the filter, white while it holds something back.
- Pinned chats stay at the top of Home. Group the remaining active chats under **Working** or **Needs you** when all are waiting. If an agent asks a question, show it in place. If its section is collapsed, count it in the heading and in the headline.
- Keep the count beside the section title and the chevron at the trailing edge. The whole heading toggles the group. A second tap can reverse a fold in progress. A collapsed group still shows waiting, failed and unread counts. In selection mode, replace the chevron with a check mark. Tapping the heading selects or clears the entire group, including hidden rows already on the phone.
- How far an agent is with its own list stands as a row of segments below what it does (`StepsBar`): done, the one it is at, still to come. From nine steps on it is one line with a share, and for a single step there is nothing. The tile only says that it works.
- What counts by itself has room for the longest it can say (`Figures`, `room`), so nothing beside it changes its lines.
- Home is one page: the headline about everything, the pinned threads, the board of what goes on now, the search, and every other thread by day. A thread stands on it once. The search stays at the upper edge once the list is past it. A filter narrows all of the page but the headline, says so below it, and counts whoever needs the user and is hidden.
- A pinned thread stands at the top in the order the user gave, whatever it does, and only the user moves it. Every other place given by hand holds until the thread has worked again, and then it comes back to the top of its section (`InboxReturns`). Those who work keep the order they are put in on this phone. Arrange includes threads in closed sections. Select visible takes only the threads Home shows. Search looks in every section. A card held over a part that is not for it goes to the nearest end of the one that is.
- Which repositories pull requests and issues are listed of is no filter (`RepositoryChoice`): it is one choice for both pages, holds for every view and stays when filters are reset. Issues of a tracker without repositories are always there. Computers are not asked about the others, and the end of the list says how many those are.
- `ThingRow` is for what is known by a picture, a name and a line below it: projects, computers, folders. `NameRow` is for what is known by its name alone, with a quiet word behind it.
- What belongs to the message box opens as a card right above it (`OverCardHost`): the models, what the plus offers, what goes on now. Never as a sheet over it. The first row of the plus menu keeps photo, camera and file actions together. Agents open above the composer. Header usage and gallery cards grow down from their controls. It is as wide as the box, also on a turned phone. While it grows, the white bar on it stays as far from its edge as it is in the end (`CardEdge`), and so does a ground (`cardGround`).
- The model picker and the plus menu use up to four tiles per row. Extra models scroll horizontally. The plus menu can grow into multiple rows. When all rows use the same model, show the model name once and give each account its own row, with usage aligned at the trailing edge.
- Preserve the order of favorites. Include the current selection and compatible accounts for the same Codex model. Keep each choice in place while the picker is open. **All models** shows the full catalog. With the keyboard open, fit the reasoning wave above or beside the level without shrinking the slider’s touch target.
- Show each provider setting with its current value. Pair **Permissions** and **Plan first** in the last row when space allows. Use a single column for larger text. The permissions list expands in place, explains each choice and marks blocked modes. Opening a permission menu never grants access. **Plan first** toggles directly. Keep each button in the same position when an override changes.
- What scrolls inside a card dissolves at its ends (`softEnds`), and only where it goes on.
- What lies on a picture, a film or the camera takes its colors from `OnPicture`. What dims a page is `Vita.colors.shade`.
- Something that goes on without an end moves by `rememberLoop`. Everything else is a spring.
- The wave shows what the agents do, unless the tab gives it a `Measure` of its own: checks and reviews on Pull requests, nothing on Issues.
- Nothing stands above a headline but the wave, which begins at the top edge behind the clock. `HeadRoom` is the room between the clock and the headline, and the wave's height follows from it. No computer is named there unless something is wrong with it.
- A step is a brightening that drifts along and never a flash: at two agents the mean light of the wave stays between 35 and 55 of 255 and changes by no more than 4.5 within half a second. Where the threads lie together each gives less, so that nothing burns out to white. `StreamTest` measures both. Steps go as one when they come closer than half a second, and no more than six are on their way (`WaveBody.step`).
- Reflect the wave on the first Home card below the header, whether it contains pinned, working, waiting or recent chats. Skip rows in flight and move the light to the next card when a section closes. Clip the reflection to both rounded ends of the card. `mirrorsWave` blurs the inverted wave and limits the light to keep text readable. With animations off, show a still reflection.
- Bright things, the threads and the particles, end where the words begin. `StrandsTest` holds the headline to a contrast of 4.5 at every moment.
- How a computer is doing stands on the ground of its page: large figures in two columns, each with its name and one line. What is full has a level, and only the processor, which never stands still, has a curve. Now is always at its right end, and with a single measurement there is only the line. Ink and the wave's color are the rule. Amber and rose are the computer's own word, never a share the app finds high. Numbers of a computer that is away turn gray and say their age. Once the numbers stand, nothing below them moves by itself: whatever there is to say has one line of its own that is there from the start, and more is behind a touch. Peaks of the processor are said once they have lasted half a minute. The disks are those of the first look.
- A widget has the wave of the app as a still, in the user's colors and in the waiting color when somebody waits. In the usage widget it measures what is left of the limit its sentence is about. More room means more to read, and only what is left goes to the wave. Its words are true for as long as they stand there: times of the day, and no "in 5 minutes". What counts up is counted by the launcher.
- The wave follows the screen during interaction. At rest, Automatic aims for 60 frames per second, then 30 after eight seconds without input or while the phone saves power. After 30 quiet seconds the header and reasoning waves ease to a stop. A touch, a new level or active work wakes them. A manual setting overrides the resting rate. Respect disabled animations in either mode.
- On Home the wave is a picture, since all it tells stands right below it. On every other place a touch opens it into a card with all who work or wait, and each row leads to its chat (`WaveRoom`). With nobody there it can't be touched. Whoever waits has a place along it (`wavePlace`), where it swells.
- A chat has the same tile as its row, also at rest, and the same wave as Home, only while its agent works or waits (`WorkWave`): behind the clock, where it takes no room. At both sides, under the clock and the signs of the phone, it is a shimmer, and it ends above the title. `HeaderTest` holds both to their contrast on every wave. When the turn is over it runs out once, and a chat at rest draws nothing.
- A chat opens where somebody had read. One whose last turn has ended since then with an answer nobody has seen opens where that answer begins, and whoever was at the end is at the end.
- Show the local time once per message, below its last paragraph or attachment. Keep it visible when the reply controls are hidden. [Tool calls](images/chat-time.png) show their start time next to their duration. A collapsed group shows the first visible call’s time. When the group opens, put the times on the individual calls.
- The line below the name of a chat says where it is. While somebody reads further up it says what they had asked for the text at the top of the screen, once their own words have left it. A touch on it leads there.
- The header of a chat, and nothing else, can be pushed aside. The next chat that works or waits comes along, its name first, and the wave stays where it is (`Beside`, `ChatsBeside`). Whoever waited longest is next. Back leads to where the first of them came from.
- `tools/check-design.py` fails for every place that makes one of these by itself, unless `tools/design-allowed.json` says why it has to.
- A thread looks the same wherever it stands: tile, name, one line that says what matters now, time or duration at the right (`Beat` in feature/home). The name is always in ink. At most one fact stands at the end of the line.
- One tile stands for a thread everywhere (`ThreadTile`), and for a project where no thread is meant (`ProjectTile`): a round window into a small stream in two colors of the project (`core/ui/sign`). The movement is the picture. There is no box, and no line around it.
- With nothing in the middle the stream crosses the window. With something there, a project's icon, an emoji, letters, the sign of an agent or of a state, that stands still at 56 % of the width and the stream runs round it. The threads never part to its left and right, or it becomes an eye.
- What stands there is set in Settings, Threads. What was chosen for one project comes first, then its emoji or text from T3, then its picture, then nothing but the stream. Without a project the stream is gray, and each thread has one of twelve courses, so that a list of them is not one picture over and over.
- While a thread works its stream flows and one light runs along it. While it waits for the user it swells and breathes slowly in the waiting color of the wave. A failure is rose and still. At rest it has the project's colors, dim and still. A project without a thread, notifications and widgets are still too, but in full color, since dim would look switched off there. How far an agent is stands in `StepsBar` and never in the tile.
- From one state to the next it takes 0.8 s. When the work ends the stream slows down and stays where it stopped for as long as anybody sees it. It never changes for another picture on screen. `WindowTest` measures that.
- A thread has one stream (`Current`). Its row, its menu and the head of its chat show the same moment of it, and two threads do not move in step.
- The name gives the course of the stream on every computer. The colors are given out on this phone so that no two projects share them while there are free ones, and then they stay.
- Whatever rests is one picture for each look, size and theme (`WindowArt`), drawn beside the main thread, and asks for no frame. What moves is drawn by the renderer (`WindowShader`). Older phones and pictures have `WindowDrawing`, which works out the same numbers, and a test holds the two together: change both.
- A window reaches a twelfth of its size beyond the room of its tile on each side, so words stay where they are. Below 24 dp what stands in the middle stands alone. Where it is small it has fewer and thicker threads.
- What stands in a window has a contrast of 3 to what lies around it on every set. A picture brings its own ground, or gets one if it could not be seen without (`PictureNote`).
- Nothing inside a tile has a `graphicsLayer` or a clip layer. A tile flies into the head of a chat as a picture of what it draws, and a layer would be missing there.
- A tile is silent for TalkBack. What it shows is said by the words of its row.
- A picture that cannot be told from the card gets a quiet ground of the other lightness. That is decided once for each picture and remembered.
- What floats over a page has `Modifier.floating(shape)`.
- What a real key has the focus on can always be seen: a row keeps the light of a touch, a choice has the white bar, and everything else gets a line round it (`Modifier.keyRing`). A finger sees none of this.
- A finished turn becomes one row after the time the user chose (`FeedTurn`, `TurnRow`): what was asked in ink, what came of it in muted words, the time at its end, and only one that went wrong says so. Rows that follow each other lie in one card, so that a chat reads like its table of contents. None folds while it is in sight, a row opens in its place, and whatever leads to something inside opens its turn first.
- A plan belongs under the request that started it. Keep one Steps row there as the agent revises its plan. The chat title opens the latest plan. Label it Earlier steps when it belongs to a previous request. Keep the same checklist in view while its reader is open. Both paths work without a helper, including when a finished turn is reopened.
- Above the message field, show the current step or the latest Live progress update. Reserve two lines for changing text. In a short window, use one line and keep the count readable at large text sizes. Keep the count still and give it a separate touch target. Text opens Now, and the count opens Steps. Only the agent’s own checklist advances the track. A question, approval or connection problem takes priority.
- In Now, put the full update first. Show at most two earlier descriptions from the same run in muted ink. When work ends while Now is open, show the outcome and a short preview that opens the reply at its first line. Only use a check mark for work that finished successfully. The collapsed message box leaves room for reading and shows a single line when the end of the chat is out of sight.
- What an agent asks in its own words stands as one line above the box when it is clearly two things or more (`AgentQuestions`). It opens a card with a field for each, and the answers go into the box and never out by themselves. In doubt nothing is found, and beside T3's own question cards nothing is shown.
- What a message that was written for the user leaves to them stands in it as words (`Marks`): a thin line in the light of the wave under what is proposed, dots under a question that still waits, in gray. No ground, no brackets, and nothing of how a model writes it. The one the card stands at is brighter. A question that ends a sentence shows its own mark and not two.
- A touch on it opens the card that asks (`Filling`), and it opens by itself once, when such a message has arrived and nobody reads, scrolls, writes or is asked something by the agent. It has the question, up to three answers as rows and a box for one's own words. Each of them stands in the message at once, so there is nothing to confirm. A touch on the row that is chosen already says that it is right. Then the card goes on to the next one, and after the last it goes. The keyboard is then as it was before the card came. An answer that is taken over from an earlier draft keeps its line and opens nothing by itself.
- An answer begins with a capital in its row only where that is sure to be right (`onItsOwn`). A name, a command, a path and code stay as they are, and so does the word in the message.
- Words that change in the middle of a message (`Rewording`): the old ones go, those around them move to their new place on their line, the new ones come. A word that has to change its line goes and comes as well and never flies across the others. `RewordingTest` looks at every picture.
- Send leads to an unanswered question once. The second press sends the message as it stands.
- The user's own prompts stand first in the list that `/` opens, under a heading that is only there with them.
- The box changes its height in one movement. Words stand in their place at once and the edge follows them (`EdgeAfter`), new ones that form have the edge with them, and what depends on the keyboard starts with it (`DockShape.typing`), not after it. `CalmBoxTest` films every change and fails for one that leaps or turns around.
- A list that changes by itself has a `Calm` (feature/home). Nothing moves while a hand is on it or has just been there, neither rows nor the headline, except what the hand did itself. A touch that comes down as something moves goes to what lay there before.
- Keep [Home previews](images/home-preview-return.png) steady throughout Back, even if the gesture is cancelled. Reuse an existing Live progress update only for the same computer, chat, turn and task step. Without one, show the current step or the agent’s own words. Returning to Home alone should never cost a helper request.
- A row says only what its heading, or the field over the list, does not. With nothing left it says the end of the last reply, or is one line high.
- A search has `SearchField`, with its cross, and a list without anything has `Empty`.
- One option is never a segment. It is a row.
- [Bubble colors](images/chat-colors.png) use the same palette in the conversation, setup and Chat preview. Expand the picker down from its label and collapse it toward that label. Turning off reply bubbles closes the agent picker and preserves the saved color. Your messages and agent replies can each follow the wave, keep a custom color or use a neutral surface. A tint covers the whole reply across Markdown blocks, with text contrast preserved in either theme.
- On a request for a secret, keep the full active field visible with its label and reveal control. Leave space above the keyboard for Save and Decline. Show scroll position on long forms without fading the input.
- First launch (`app/first`) opens with a caption-free animation. Tapping anywhere skips to the welcome screen. Pair a computer first. Only two pages stand between that and Home: notifications, which need a yes, and helpers, which cost tokens. Everything else is behind Personalize (`Personal`), and Review links back to each choice. The sample workspace and the chat tour are optional. If Android ends setup, resume at the last step. Replaying setup from Settings keeps paired computers and drafts.
- One light goes through all of it and is never cut (`FirstLight`). The mark of the app straightens into the upright line that the film begins to write with, in the movement in which it opens into a wave elsewhere (`Unfold.gather`). The film leaves the wave of the first page. It draws back to the upper edge as the next page comes, pours out of the computer once that is connected, goes back up, and is the wave of Home. The button becomes the frame for the code, and that light closes on the computer. The pages are only words and buttons over it. Where the light is follows from how far a page has come, so whoever turns a page round turns the light round. `FirstWalkTest` looks at every picture for one that leaps.
- A light runs round the one thing a page is about (`Modifier.lit`): the frame for the code, and what a step of the tour shows. It goes over from one thing to the next. It runs quicker while something is on its way, and is red for a moment when that was not it.
- When the app starts, the mark that Android's splash screen shows unfolds where it stands until it is a calm wave from edge to edge, and that goes straight up into the wave of the page (`Opening`). It is one movement of 0.8 s over a page that is there and in use. Every line is one smooth curve in every picture: what goes over is the direction of a line and never its points, and its bend runs out along all of it first (`Turning`, `TurningTest`). The mark stays one full surface until its threads part, and its cuts open from their tips to the edge as a zip does (`MarkSurface`). The page comes out from under the wave while that still rises, from below, and its headline last and as a whole. The cards can be read after 0.42 s and the headline after 0.64 s, and `OpeningReadTest` keeps it at that. No words ever lie under the threads.
- In a chat it becomes the small wave behind the clock, and on a page without a wave it runs out at the upper edge. A touch hurries it and changes nothing else: it goes the same way in a third of the time and never fades, and the page goes along with the finger at once. Whoever goes on to something else has it gone within 0.12 s. Only a cold start has it. With battery saver on, on a start that is not cold, and beside an open chat on a tablet, the mark goes first and then the page comes, in a quarter of a second for both (`SplashLeaves`). With animations off each takes one picture. A mark never lies over words.
- The first picture of Home is the right one. Until its computers answer everything stands as it was seen last: the headline, who works and at what, what is asked, the icon and the colors of each tile, a limit that was nearly used up. Nothing is said of a connection before it has failed to come for five seconds. When a computer says the same again nothing changes, and `OpeningSameTest` holds that to the word and the pixel.
- Examples are the real screens fed by a computer that lives in the app (`ExampleComputer`). They have a `Graph` of their own, no network, and nothing of them is kept. Where the name of a computer would stand they say "Examples".
- The tour lights what is really there: `Modifier.tourSpot`. Its light comes from the edge of the phone and goes back there at the end. A new step is a `TourSpot` with a title, one short line and one anchor. Its card stands where the thumb is. It always runs on the examples, so everything it shows can be tried.

### On the edge

- The message box comes first. Only the visible pet and the 5 dp around it take a touch, ending at the upper edge of the box. A vertical drag scrolls the page. A tap gets a quick answer. Holding still or moving sideways pets it. Both leave the draft and keyboard as they were.
- A pet does something by itself only where something moves anyway: as it comes up, after a hand has left it, when a pull request was merged, and as it falls asleep. Then it may have a habit (`Nature`), the same one only after hours.
- The pet’s room is in Pets and celebrations. A treat can be given there. A screen reader can also open the room or give a treat from the pet itself.

## Layout

- The screen margin is 24 dp. Text on every screen starts on that line: title, rows, section names. Cards sit at 12 dp with 12 dp inside, so their text lands on the same line.
- Spacing comes from 4, 8, 12, 16, 24, 32 and 48. Space separates groups.
- Rows of a list lie on a solid raised card (`Modifier.listCard`), parted by a thin line that starts where their text does. Headings stand between cards, on the ground. A list is never see-through.
- Where rows move (`animateItem`), the card belongs to the list: `rememberListCards`, `cardGround` on the list, `cardPart` on each row. Its edges and corners follow its first and last row on their spring, and what lies on it ends there. `listCard` is only for rows that stand still. `CardEdgeTest` looks at the corners in every frame.
- One thing leads each screen. If two things compete, one of them is wrong.
- At most two levels of surface: the ground and a raised card. Never a card in a card.
- Primary actions sit in the lower half, within reach of a thumb. Nothing important lives only in a corner.
- Align by eye. Icons have optical weight: a chevron or a plus moves a pixel or two until it looks centered.

## Type

| Role | Use |
| --- | --- |
| `headline` | One per screen, says the situation: "Three waiting for your review". |
| `title` | Sheet titles and the collapsed bar. |
| `row` | The name of a thing. |
| `body` | Reading. Never below 16 sp, never wider than about 70 characters. |
| `small` | Facts about a thing. Muted. |
| `label` | Buttons, chips, section names. |
| `code` | Code, paths, hashes. |

Hierarchy comes from size and gray first, weight second. Numbers that change use tabular figures. Titles wrap to two lines before they truncate, and paths truncate in the middle.

## Color

Ink, muted and faint do almost all the work. Outside the wave a color must answer "what does it mean": blue is a link, amber warns, red failed or removes, green added or passed. No tinted backgrounds for decoration and no gradients outside the wave.

The grays of the default look (Anthracite) have no hue at all, however much saturation there is. Saturation then only makes the colors that mean something stronger.

**A ring for a step, a stream for the whole.** The ring that turns (`LiveSign`) stands for the one step that runs, in the chat. What an agent is at as a whole flows (`WorkSign`), a short piece of the wave in front of the line in the message box. So the two never look like one thing said twice.

**One light.** Whatever shines or works outside the wave, such as thinking and the line in the message box, takes its colors from the wave the user chose: `Vita.light`. Whatever waits for the user has the color in which the wave swells for it: `Vita.asks`. Polishing does so too until the user gives it colors of its own: `Vita.polish`. What something does is said by one ring, `LiveSign`: a light runs round it while it works, it is teal with a point while it waits for the user, rose with a bar when something is wrong, closed with a check when it is settled. There are no breathing dots. The time an agent works for has this color too (`Vita.of`), in the light theme as dark as words need it. Marks of a list have no color, since a list means nothing by itself.

The wave has colors of its own (`Waves.kt`, `Vita.wave`), apart from the app's. The app colors tint only the grays. A set has a start, a body, an end, a light for the crest, and a waiting color that has to stand out from all of them. The default runs from luminous green into turquoise. In the light theme `inked` darkens a set until it can be seen on paper. `WaveTest` checks every set on every ground, so a new one is a line in the table. Color is never the only sign that somebody waits: the headline says it too.

## Corners

Corners are continuous curves (`Squircle`), not circular arcs. Nested corners are concentric: inner radius is outer radius minus the gap.

| Thing | Radius |
| --- | --- |
| Sheet | 34 |
| Card | 24 |
| Button, field | 18 |
| Chip | full |
| Code block, thumbnail | 16 |

## Motion

Motion explains where something came from and where it went. If it explains nothing, it goes.

- **Grow**: a touched thing becomes the screen it opens, and shrinks back into itself. Pass the origin to `Navigator.open`.
- **Rise**: a sheet comes from below, follows the finger, and leaves with the speed it was thrown.
- **Morph**: a control changes state by changing shape: send to stop, plus to close, circle to check.
- **Settle**: rows move to make room. New ones fade in where they belong. Nothing flies in.
- Everything is a spring and can be caught mid-way. Nothing blocks input. A second tap always works.
- One gesture moves one group. No staggered entrances for lists, and no animation on first load.
- Text never slides to its place while it is being read.

## Touch

- Feedback starts on touch down, within one frame. Rows light up softly. In a card the light is the row's part of it, from edge to edge and with the corners of the card, over all that belongs to a row that can be held. The row finds its card by itself (`touchRow`, `CardPart`), and only what lies in none has a box of its own. Buttons and cards give way.
- What the hand feels comes from one small vocabulary, `Haptics`. Its strengths stand in one table, `Feel`, and nowhere else. One meaning always feels the same, one touch is answered once by the firmest of what is said in the same moment, and scrolling and moving between places stay silent. By itself the phone says only that words arrive and that an agent needs the user.

| Call | Says | Feels |
| --- | --- | --- |
| `press` | A button gives way | a light tick |
| `tick` | The choice moved on by one, a switch turned, a gesture went far enough to count | a tick |
| `mark`, `end` | A mark of a scale passes, a whole one, the scale goes no further | very light, a tick, a click |
| `level` | A level of effort is reached | from a light tick at the lowest to a firm click at the highest, the endless one turns on |
| `commit` | Done for good: sent, saved, pinned, settled, answered, a pulled list lets go | a click |
| `reject` | Refused or failed | two clicks |
| `lift` | A menu or a row comes up under a held finger | a soft start and a firm click |
| `begin`, `finish` | The phone begins and stops to listen or to record | rising, falling |
| `arrive` | What was asked for is here: the answer is complete, the text is polished | a soft pair |
| `needed` | An agent on screen needs the user | two ticks, apart |
| `word` | A word of an answer arrives (`WordRhythm`) | barely there, at most eight a second, uneven like the words |
| `stroke` | A finger strokes a pet | barely there, one for every bit of its way |
| `charge`, `release` | A press fills up, and lets go | eight beats that rise from hardly there to strong, one firm click |

- The white bar ticks by itself where a touch moves it. Whoever is told of the choice does not tick again.
- Destructive actions ask only when they cannot be undone. Otherwise act at once and offer Undo.

### Press and hold Send

Holding Send polishes the message, and all of its light comes from the button. A ring fills around it and beats under the finger, the edge of the box swells there and gives way a little, light floods the box from there, fine dust comes out of the words into the button, and the arrow turns into the sign of polishing. When the ring is full the light shoots round the box both ways, the dust leaves again and one soft ring runs over the box. While it works the edge stays thick at the button and thin on the far side, and the button sends slow pulses round it. With the new words all of it goes back into the button. Without animations there is only the ring and a still edge that is thicker at the button. Every word keeps a contrast of 4.5 on the flooded box (`HoldLightTest`). Let go early, the light flows back and nothing else happens. A short tap sends. While it works the same button stops it, and afterwards the way back stands beside it.

## States

- **Loading**: show the saved copy. With none, skeletons in the exact shape of the content, after 150 ms, so fast loads show nothing.
- **Empty**: one line that says what will appear here, and the action that fills it.
- **Error**: what happened, in the user's words, next to the thing it happened to, with the way out.
- **Offline**: everything stays readable. Actions queue and say so.

## Words

Plain, short, sentence case, no exclamation marks. Buttons say what they do: "Send review", not "OK". Name the machine and the thread instead of "the server" and "the item". Never explain the interface.

## Check before calling a screen finished

1. Blur your eyes: is the most important thing still the most visible?
2. Does every left edge line up?
3. Remove one element. Was it needed?
4. Longest realistic text, 200% font size, light theme, one-handed use.
5. Interrupt every animation half way.
6. Does it look right with 0, 1, 3 and 300 items?
