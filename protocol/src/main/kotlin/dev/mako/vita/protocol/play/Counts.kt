package dev.mako.vita.protocol.play

/** What is counted for achievements and wishes, in all and for each day. Saved by name, so none may be renamed. */
enum class Count {
    Messages, Plans, Voiced, Pictures, Polished,

    /** Messages with the words of the one before. */
    Echoes,
    Answers, Questions, OwnWords, Noes, Soon,
    Reads, Merges, Greens, Reviews, Changes, Approvals,
    Settles, Olds, Clears, Snoozes,
    Cares, Strokes, Treats,
    Wishes,

    /** Days with a deed, and days after one, two or seven without. */
    Days, Returns, TwoOff, WeekOff,

    /** Days on which something was so. [DayMarks] and [DayEnds] say what. */
    ReadDays, ReadFirst, ReadThree, SettleDays, BothSides, CareDays, AllCare, WishDays, AllWishes, Tickled, Fed,
    Fridays, FullMoons, LeapDays, BriefDays, QuietDays, SingleDays,

    /** Times of the year, each once a year. */
    Solstices, Equinoxes, NewYears, Birthdays,

    /** One bit for each month of the year that had a day. */
    MonthSet,

    /** The phone's clock was moved on, and no day came of it. */
    ClockMoves,
}

operator fun Growth.get(count: Count): Int = counts[count.name] ?: 0
operator fun Today.get(count: Count): Int = counts[count.name] ?: 0

internal val Hows: Map<How, Count> = mapOf(
    How.Plan to Count.Plans, How.Voice to Count.Voiced, How.Picture to Count.Pictures, How.Polished to Count.Polished,
    How.Question to Count.Questions, How.Words to Count.OwnWords, How.No to Count.Noes, How.Soon to Count.Soon,
    How.Changes to Count.Changes, How.Approves to Count.Approvals, How.Green to Count.Greens,
    How.Old to Count.Olds, How.Last to Count.Clears,
    How.Stroke to Count.Strokes, How.Treat to Count.Treats,
)
