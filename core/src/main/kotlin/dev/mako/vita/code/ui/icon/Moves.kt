package dev.mako.vita.code.ui.icon

import dev.mako.vita.code.ui.Icons
import kotlin.math.PI
import kotlin.math.sin

/** Where a piece of an icon stands for one frame, on the grid of 24. */
internal class Pose {
    var x = 0f
    var y = 0f
    var turn = 0f
    var pivotX = 12f
    var pivotY = 12f
    var wide = 1f
    var high = 1f
    var seen = 1f

    /** How much of the line is drawn, from where the pen began. */
    var drawn = 1f

    fun rest() {
        x = 0f; y = 0f; turn = 0f; pivotX = 12f; pivotY = 12f; wide = 1f; high = 1f; seen = 1f; drawn = 1f
    }

    fun pivot(x: Float, y: Float) { pivotX = x; pivotY = y }
}

internal class Piece(val path: String, val pose: Pose.(Float) -> Unit = {})

/** The one movement of an icon. At rest its pieces are the icon. */
internal class Move(val way: Way, vararg val pieces: Piece) {
    enum class Way {
        /** Pushed away from its place to about 1, and back by itself. It swings a little past 0. */
        Nudge,

        /** As [Nudge], and it swings on for a while. */
        Swing,

        /** From 0 to 1. */
        Draw,

        /** One round from 0 to 1, or round after round while something goes on. */
        Round,
    }
}

/** Out and back once while [at] goes from 0 to 1. */
private fun arch(at: Float) = sin(PI.toFloat() * at.coerceIn(0f, 1f))

/** 0 until [from], 1 from [to] on. */
private fun share(at: Float, from: Float, to: Float) = ((at - from) / (to - from)).coerceIn(0f, 1f)

private fun nudge(path: String, x: Float = 0f, y: Float = 0f) = Move(Move.Way.Nudge, Piece(path) { this.x = x * it; this.y = y * it })

private fun Pose.spin(at: Float, around: Float = 360f) { turn = around * at }

private val ReadAloudOut: Pose.(Float) -> Unit = { seen = 1f - 0.75f * arch(it * 1.6f) }

/** Only signs whose movement says what happens. The others stand still. */
internal val Moves: Map<String, Move> = with(Pieces) {
    hashMapOf(
        Icons.Settle to Move(Move.Way.Draw, Piece(SettleTray) { y = 0.9f * arch(share(it, 0.45f, 1f)) }, Piece(SettleCheck) { drawn = it; y = 0.9f * arch(share(it, 0.45f, 1f)) }),
        Icons.Reopen to Move(Move.Way.Draw, Piece(ReopenTray), Piece(ReopenArrow) { drawn = it }),
        Icons.Snooze to Move(Move.Way.Round, Piece(SnoozeFace), Piece(SnoozeHand) { spin(it) }, Piece(SnoozeShort)),
        Icons.SettleSelf to Move(Move.Way.Round, Piece(SettleSelfTray), Piece(SettleSelfClock), Piece(SettleSelfHand) { pivot(12f, 8.1f); spin(it) }),
        Icons.Wake to Move(Move.Way.Nudge, Piece(WakeSun) { y = -1.1f * it }, Piece(WakeRays) { pivot(12f, 15.25f); wide = 1f + 0.12f * it; high = wide }, Piece(WakeGround)),
        Icons.Pin to Move(Move.Way.Nudge, Piece(PinPin) { y = -2.6f * it; pivot(12f, 20f); turn = 7f * it }),
        Icons.Unpin to nudge(Icons.Unpin, y = -2f),
        Icons.Rename to Move(Move.Way.Draw, Piece(RenamePencil) { x = 3.2f * arch(it) }, Piece(RenameLine) { drawn = it }),
        Icons.Pencil to Move(Move.Way.Nudge, Piece(PencilPencil) { x = 1.3f * it; pivot(4.6f, 19.4f); turn = 7f * it }, Piece(PencilBand) { x = 1.3f * it; pivot(4.6f, 19.4f); turn = 7f * it }),
        Icons.Archive to Move(Move.Way.Nudge, Piece(ArchiveLid) { y = -1.7f * it.coerceAtLeast(0f); pivot(20f, 9.3f); turn = 9f * it.coerceAtLeast(0f) }, Piece(ArchiveBox), Piece(ArchiveLabel)),
        Icons.Unarchive to Move(Move.Way.Nudge, Piece(UnarchiveLid) { y = -1.4f * it.coerceAtLeast(0f); pivot(20f, 9.3f); turn = 9f * it.coerceAtLeast(0f) }, Piece(UnarchiveBox), Piece(UnarchiveArrow) { y = -1.1f * it }),
        Icons.Trash to Move(Move.Way.Nudge, Piece(TrashLid) { pivot(19.25f, 6.9f); turn = 17f * it.coerceAtLeast(0f) }, Piece(TrashCan)),
        Icons.NewThread to Move(Move.Way.Nudge, Piece(NewThreadBubble), Piece(NewThreadPlus) { pivot(12f, 10.8f); wide = 1f + 0.22f * it; high = wide }),
        Icons.Share to Move(Move.Way.Nudge, Piece(ShareBox), Piece(ShareArrow) { y = -1.9f * it }),
        Icons.Save to Move(Move.Way.Nudge, Piece(SaveTray), Piece(SaveArrow) { y = 1.5f * it }),
        Icons.SaveToPhone to Move(Move.Way.Nudge, Piece(SaveToPhonePhone), Piece(SaveToPhoneArrow) { y = 1.8f * it }),
        Icons.OpenIn to Move(Move.Way.Nudge, Piece(OpenInBox), Piece(OpenInArrow) { x = 1.5f * it; y = -1.5f * it }),
        Icons.MoveComputer to Move(Move.Way.Nudge, Piece(MoveComputerScreen), Piece(MoveComputerFoot), Piece(MoveComputerArrow) { x = 2f * it }),
        Icons.InChat to Move(Move.Way.Nudge, Piece(InChatBubble), Piece(InChatArrow) { x = 1.4f * it; y = -1.4f * it }),
        Icons.Compare to Move(Move.Way.Nudge, Piece(CompareHalves), Piece(CompareLine) { x = 1.6f * it }),
        Icons.Copy to Move(Move.Way.Nudge, Piece(CopyUnder) { x = -0.6f * it; y = -0.6f * it }, Piece(CopyFront) { x = 1.1f * it; y = 1.1f * it }),
        Icons.Refresh to Move(Move.Way.Round, Piece(RefreshTurn) { pivot(12f, 12.3f); spin(it) }),
        Icons.Rotate to Move(Move.Way.Round, Piece(RotateArc) { pivot(12f, 12.3f); spin(it, -360f) }),
        Icons.Reset to Move(Move.Way.Round, Piece(ResetArc) { pivot(12f, 12.3f); spin(it, -360f) }, Piece(ResetDot)),
        Icons.GoBack to Move(Move.Way.Round, Piece(GoBackArc) { pivot(12f, 12.3f); turn = -26f * arch(it) }, Piece(GoBackHand) { pivot(12f, 12.4f); spin(it, -360f) }, Piece(GoBackShort)),
        Icons.Bell to Move(Move.Way.Swing, Piece(BellBell) { pivot(12f, 4f); turn = 13f * it }, Piece(BellClapper) { x = -1.6f * it }),
        Icons.Terminal to Move(Move.Way.Nudge, Piece(TerminalPrompt), Piece(TerminalCursor) { seen = 1f - it }),
        Icons.Search to Move(Move.Way.Nudge, Piece(SearchGlass) { x = -1.1f * it; y = -1.1f * it }),
        Icons.Eye to Move(Move.Way.Nudge, Piece(EyeEye) { high = 1f - 0.82f * it }, Piece(EyePupil) { high = 1f - 0.9f * it }),
        Icons.RequestReview to Move(Move.Way.Nudge, Piece(RequestReviewEye), Piece(RequestReviewPupil), Piece(RequestReviewPlus) { pivot(18.6f, 18.2f); wide = 1f + 0.25f * it; high = wide }),
        Icons.Select to Move(Move.Way.Draw, Piece(SelectRing), Piece(SelectCheck) { drawn = it }),
        Icons.Check to Move(Move.Way.Draw, Piece(CheckCheck) { drawn = it }),
        Icons.CatchUp to Move(Move.Way.Draw, Piece(CatchUpTop) { drawn = share(it, 0f, 0.8f) }, Piece(CatchUpLow) { drawn = share(it, 0f, 0.8f) }, Piece(CatchUpMiddle) { drawn = share(it, 0f, 0.8f) }, Piece(CatchUpDot) { pivot(18.9f, 12f); wide = share(it, 0.7f, 1f); high = wide }),
        Icons.Steer to Move(Move.Way.Draw, Piece(SteerWay) { drawn = share(it, 0f, 0.8f) }, Piece(SteerHead) { drawn = share(it, 0.7f, 1f) }),
        Icons.Reply to Move(Move.Way.Nudge, Piece(ReplyArrow) { x = -1.6f * it }),
        Icons.DraftReply to Move(Move.Way.Draw, Piece(DraftReplyBubble), Piece(DraftReplyLine) { drawn = it }, Piece(DraftReplyCaret) { x = -6.2f * (1f - it) }),
        Icons.Help to Move(Move.Way.Draw, Piece(HelpPencil) { x = 2.4f * arch(it) }, Piece(HelpLine) { drawn = it }),
        Icons.Polish to Move(Move.Way.Draw, Piece(PolishRows), Piece(PolishLine) { drawn = it }),
        Icons.Now to Move(Move.Way.Draw, Piece(NowLine) { drawn = share(it, 0f, 0.85f) }, Piece(NowDot) { pivot(19.4f, 12f); wide = share(it, 0.75f, 1f); high = wide }),
        Icons.ReadAloud to Move(Move.Way.Round, Piece(ReadAloudSpeaker), Piece(ReadAloudNear) { ReadAloudOut(it) }, Piece(ReadAloudFar) { ReadAloudOut((it - 0.3f).coerceAtLeast(0f)) }),
        Icons.Mic to Move(Move.Way.Round, Piece(MicHead) { y = -0.8f * arch(it) }, Piece(MicStand) { y = 0.4f * arch(it) }),
        Icons.Camera to Move(Move.Way.Nudge, Piece(CameraBody), Piece(CameraLens) { pivot(12f, 13f); wide = 1f - 0.45f * it; high = wide }),
        Icons.Gauge to Move(Move.Way.Swing, Piece(GaugeDial), Piece(GaugeNeedle) { pivot(12f, 13f); turn = -55f * it }),
        Icons.Send to nudge(Icons.Send, y = -1.8f),
        Icons.Up to nudge(Icons.Up, y = -1.8f),
        Icons.Down to nudge(Icons.Down, y = 1.8f),
        Icons.Left to nudge(Icons.Left, x = -1.8f),
        Icons.Right to nudge(Icons.Right, x = 1.8f),
        Icons.Back to nudge(Icons.Back, x = -1.8f),
        Icons.Next to nudge(Icons.Next, x = 1.8f),
        Icons.Chevron to nudge(Icons.Chevron, y = 1.5f),
        Icons.ChevronUp to nudge(Icons.ChevronUp, y = -1.5f),
    )
}
