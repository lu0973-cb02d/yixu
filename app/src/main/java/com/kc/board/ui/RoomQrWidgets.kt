package com.kc.board.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun RoomQrCode(code: String, modifier: Modifier = Modifier) {
    val invite = remember(code) { RoomQrCodec.invitation(code) } ?: return
    RoomInviteQrCode(invite, modifier)
}

@Composable
internal fun RoomInviteQrCode(invite: RoomInvite, modifier: Modifier = Modifier) {
    val matrix = remember(invite) { RoomQrCodec.grid(invite) }
    Canvas(modifier.size(150.dp).clip(RoundedCornerShape(10.dp)).background(Color.White)
        .semantics { contentDescription = "房间 " + invite.code + " 的邀请二维码" }) {
        val unit = (size.minDimension / matrix.width).toInt()
        if (unit == 0) return@Canvas
        val left = ((size.width - matrix.width * unit) / 2).toInt()
        val top = ((size.height - matrix.height * unit) / 2).toInt()
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix.get(x, y))
            drawRect(Color(0xFF102824), Offset((left + x * unit).toFloat(), (top + y * unit).toFloat()), Size(unit.toFloat(), unit.toFloat()))
    }
}

