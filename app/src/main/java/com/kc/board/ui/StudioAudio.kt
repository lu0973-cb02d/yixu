package com.kc.board.ui

import androidx.annotation.RawRes
import androidx.compose.runtime.staticCompositionLocalOf
import com.kc.board.R

internal typealias StudioCue = com.kc.board.shared.audio.StudioCue

internal fun interface StudioSound {
    fun play(cue: StudioCue)
}

internal val LocalStudioAudio = staticCompositionLocalOf<StudioSound> { StudioSound {} }

@get:RawRes
internal val StudioCue.sample: Int get() = when (this) {
    StudioCue.PLACE_SELF -> R.raw.stone_tap
    StudioCue.PLACE_OPPONENT -> R.raw.stone_opponent
    StudioCue.WIN_LINE -> R.raw.win_line
    StudioCue.WIN_LINE_REDUCED -> R.raw.win_line_reduced
    StudioCue.RESULT_FIVE -> R.raw.table_finish
    StudioCue.RESULT_OTHER -> R.raw.result_other
    StudioCue.MEMBER_JOINED -> R.raw.member_joined
    StudioCue.MEMBER_LEFT -> R.raw.member_left
    StudioCue.MEMBER_DROPPED -> R.raw.member_dropped
    StudioCue.ROLE_CHANGED -> R.raw.role_changed
    StudioCue.ROUND_STARTED -> R.raw.round_started
    StudioCue.SEAT_REQUESTED -> R.raw.seat_requested
    StudioCue.SEAT_ACCEPTED -> R.raw.seat_accepted
    StudioCue.SEAT_REJECTED -> R.raw.seat_rejected
    StudioCue.ROOM_CLOSED -> R.raw.room_closed
    StudioCue.SCAN_OK -> R.raw.scan_ok
    StudioCue.SCAN_INVALID -> R.raw.scan_invalid
    StudioCue.READY_TOGGLED -> R.raw.ready_toggled
    StudioCue.ROLL_DICE -> R.raw.dice_tap
    StudioCue.CALL_CAPTURE -> R.raw.call_capture
    StudioCue.CALL_CHECK -> R.raw.call_check
    StudioCue.CALL_MATE -> R.raw.call_mate
    StudioCue.CALL_STALEMATE -> R.raw.call_stalemate
}

