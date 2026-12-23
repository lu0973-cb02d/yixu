package com.kc.board

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.kc.board.ui.KBoardApp
import com.kc.board.ui.RoomInviteInbox
import com.kc.board.ui.receive

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened again from the recent apps, the task still carries the link it was once started with.
        val again = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !again) RoomInviteInbox.receive(intent)
        setContent { KBoardApp() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        RoomInviteInbox.receive(intent)
    }
}
