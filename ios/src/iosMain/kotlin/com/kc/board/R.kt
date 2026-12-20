package com.kc.board

/** The Android app's sound resources by number; [names] holds the file each stands for (copied into the app bundle). */
object R {
    object raw {
        const val stone_tap = 0
        const val stone_opponent = 1
        const val win_line = 2
        const val win_line_reduced = 3
        const val table_finish = 4
        const val result_other = 5
        const val member_joined = 6
        const val member_left = 7
        const val member_dropped = 8
        const val role_changed = 9
        const val round_started = 10
        const val seat_requested = 11
        const val seat_accepted = 12
        const val seat_rejected = 13
        const val room_closed = 14
        const val scan_ok = 15
        const val scan_invalid = 16
        const val ready_toggled = 17
        const val dice_tap = 18
        const val call_capture = 19
        const val call_check = 20
        const val call_mate = 21
        const val call_stalemate = 22
        val names = listOf(
            "stone_tap", "stone_opponent", "win_line", "win_line_reduced", "table_finish", "result_other", "member_joined",
            "member_left", "member_dropped", "role_changed", "round_started", "seat_requested", "seat_accepted", "seat_rejected",
            "room_closed", "scan_ok", "scan_invalid", "ready_toggled", "dice_tap", "call_capture", "call_check", "call_mate",
            "call_stalemate",
        )
    }
}
