package com.kc.board.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// What this trial build leaves out, each saying so on screen: pictures, internet play, parties.

internal object RoomInviteInbox { val pending: Any? = null }

@Composable
private fun NotYet(title: String, text: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioHeader(title, onBack)
        Text(text, color = KBoardColors.mutedInk, fontSize = 15.sp, lineHeight = 24.sp)
    }
}

@Composable internal fun RoomsScreen(onBack: () -> Unit) =
    NotYet("联机对局", "苹果试装版先只有单机：人机对战和同桌对战都能玩。联机房间在后面的版本加入。", onBack)

@Composable internal fun PartyScreen(onBack: () -> Unit) =
    NotYet("聚会计分", "聚会计分在后面的版本加入。", onBack)

@Composable internal fun onlineConfigured() = false

@Composable internal fun AccountSettingsSection() =
    Text("苹果版的联机在后面的版本加入。", Modifier.fillMaxWidth().padding(start = 4.dp), color = KBoardColors.mutedInk, fontSize = 13.sp)

@Composable
internal fun WithImageEditor(content: @Composable (ImageEditor) -> Unit) {
    var message by remember { mutableStateOf("") }
    var profile by remember { mutableStateOf(true) }
    val later = { slot: ImageSlot -> message = "苹果试装版暂时不能自选图片"; profile = slot == ImageSlot.AVATAR }
    content(ImageEditor(later, later, { text, near -> message = text; profile = near }, message, profile))
}

internal fun decodeAvatar(@Suppress("UNUSED_PARAMETER") value: String): ImageBitmap? = null
internal fun removeBackground(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") slot: ImageSlot) {}
@Composable internal fun PhotoBackdrop(@Suppress("UNUSED_PARAMETER") slot: ImageSlot, @Suppress("UNUSED_PARAMETER") modifier: Modifier) {}
@Composable internal fun SlotThumbnail(@Suppress("UNUSED_PARAMETER") slot: ImageSlot, @Suppress("UNUSED_PARAMETER") modifier: Modifier = Modifier) {}
