package com.kc.board.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kc.board.shared.deal.mahjong.Tile
import com.kc.board.shared.deal.mahjong.TileSuit

/** Width : height of a standing mahjong tile face. */
internal const val TILE_RATIO = 0.74f

private val TileIvory = Color(0xFFF7F1E1)
private val TileIvoryEdge = Color(0xFFD9CFB4)
private val TileBack = Color(0xFF1F6B55)
private val InkBlack = Color(0xFF1E2226)
private val InkRed = Color(0xFFC0392B)
private val InkGreen = Color(0xFF1F7A4D)
private val InkBlue = Color(0xFF1F4E8C)
private val InkGold = Color(0xFFB8862B)

private val NUMERALS = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九")

/** Positions (fractions of the face) of the dots or sticks for ranks 1..9. */
private val PIPS: List<List<Pair<Float, Float>>> = listOf(
    listOf(.5f to .5f),
    listOf(.5f to .27f, .5f to .73f),
    listOf(.25f to .2f, .5f to .5f, .75f to .8f),
    listOf(.3f to .27f, .7f to .27f, .3f to .73f, .7f to .73f),
    listOf(.27f to .22f, .73f to .22f, .5f to .5f, .27f to .78f, .73f to .78f),
    listOf(.3f to .2f, .7f to .2f, .3f to .5f, .7f to .5f, .3f to .8f, .7f to .8f),
    listOf(.22f to .14f, .5f to .25f, .78f to .36f, .3f to .6f, .7f to .6f, .3f to .86f, .7f to .86f),
    listOf(.3f to .14f, .7f to .14f, .3f to .38f, .7f to .38f, .3f to .62f, .7f to .62f, .3f to .86f, .7f to .86f),
    listOf(.22f to .2f, .5f to .2f, .78f to .2f, .22f to .5f, .5f to .5f, .78f to .5f, .22f to .8f, .5f to .8f, .78f to .8f),
)

internal fun tileDescription(tile: Tile?, faceUp: Boolean = true) = if (tile == null || !faceUp) "牌背" else tile.label

/**
 * One mahjong tile. A null [tile] or [faceUp] false shows the green back. [selected] lifts it by 10dp
 * (leave that room above), [highlight] draws a gold ring (the latest discard, a tile you could win on).
 */
@Composable
internal fun MahjongTile(
    tile: Tile?,
    width: Dp,
    modifier: Modifier = Modifier,
    faceUp: Boolean = true,
    selected: Boolean = false,
    highlight: Boolean = false,
    dimmed: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val motion = LocalMotion.current
    val lift by animateDpAsState(if (selected) 10.dp else 0.dp, if (motion) tween(110) else snap(), label = "麻将上移")
    val paint = remember { boardTextPaint() }
    val description = tileDescription(tile, faceUp) + if (selected) "，已选中" else ""
    val shape = RoundedCornerShape(width * .14f)
    Canvas(
        modifier.width(width).aspectRatio(TILE_RATIO)
            .offset { IntOffset(0, -lift.roundToPx()) }
            .alpha(if (dimmed) .45f else 1f)
            .shadow(if (selected) 5.dp else 1.5.dp, shape, clip = false)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics { contentDescription = description },
    ) {
        val r = size.width * .14f
        if (tile == null || !faceUp) {
            drawRoundRect(TileIvory, cornerRadius = CornerRadius(r))
            drawRoundRect(TileBack, Offset(0f, size.height * .1f), Size(size.width, size.height * .9f), CornerRadius(r))
            drawRoundRect(Color.White.copy(alpha = .14f), Offset(size.width * .14f, size.height * .22f),
                Size(size.width * .72f, size.height * .66f), CornerRadius(r * .7f), style = Stroke(size.width * .04f))
        } else {
            // Thick ivory body with a darker lower edge, then the face.
            drawRoundRect(TileIvoryEdge, cornerRadius = CornerRadius(r))
            drawRoundRect(
                Brush.verticalGradient(listOf(Color.White, TileIvory)),
                size = Size(size.width, size.height * .93f), cornerRadius = CornerRadius(r),
            )
            drawTileFace(tile, paint)
        }
        if (highlight) drawRoundRect(Color(0xFFE9A93A), cornerRadius = CornerRadius(r), style = Stroke(size.width * .09f))
        if (selected) drawRoundRect(Color(0xFF2F8F6A), cornerRadius = CornerRadius(r), style = Stroke(size.width * .06f))
    }
}

private fun DrawScope.drawTileFace(tile: Tile, paint: Paint) {
    val w = size.width
    val h = size.height * .93f
    val center = Offset(w / 2, h / 2)
    when (tile.suit) {
        TileSuit.WAN -> {
            boardText(NUMERALS[tile.rank - 1], Offset(w / 2, h * .3f), w * .46f, InkBlack, paint)
            boardText("萬", Offset(w / 2, h * .7f), w * .5f, InkRed, paint)
        }
        TileSuit.TONG -> drawPips(tile.rank, w, h) { i, at, unit ->
            val color = when { tile.rank == 1 -> InkRed; (tile.rank == 5 || tile.rank == 9) && i == tile.rank / 2 -> InkRed; else -> InkBlue }
            drawCircle(color, unit, at)
            drawCircle(Color.White, unit * .55f, at)
            drawCircle(if (color == InkRed) InkRed else InkGreen, unit * .32f, at)
        }
        TileSuit.TIAO -> if (tile.rank == 1) {
            // 一条: a single tall gold-and-green stem with a crest, standing in for the traditional bird.
            drawRoundRect(InkGreen, Offset(w * .44f, h * .2f), Size(w * .12f, h * .62f), CornerRadius(w * .06f))
            drawCircle(InkRed, w * .12f, Offset(w / 2, h * .2f))
            drawCircle(InkGold, w * .07f, Offset(w / 2, h * .82f))
        } else drawPips(tile.rank, w, h) { i, at, unit ->
            val stick = Size(unit * .8f, unit * 2.2f)
            val color = if ((tile.rank == 5 || tile.rank == 9) && i == tile.rank / 2 || tile.rank == 7 && i == 0) InkRed else InkGreen
            drawRoundRect(color, Offset(at.x - stick.width / 2, at.y - stick.height / 2), stick, CornerRadius(stick.width / 2))
            drawLine(Color.White.copy(alpha = .7f), Offset(at.x - stick.width / 2, at.y), Offset(at.x + stick.width / 2, at.y), unit * .12f)
        }
        TileSuit.WIND -> boardText("东南西北"[tile.rank - 1].toString(), center, w * .66f, InkBlue, paint)
        TileSuit.DRAGON -> when (tile.rank) {
            1 -> boardText("中", center, w * .7f, InkRed, paint)
            2 -> boardText("發", center, w * .66f, InkGreen, paint)
            else -> drawRoundRect(InkBlue, Offset(w * .2f, h * .2f), Size(w * .6f, h * .6f), CornerRadius(w * .06f), style = Stroke(w * .07f))
        }
        TileSuit.BAIDA -> {
            drawCircle(InkGold.copy(alpha = .18f), w * .4f, center)
            boardText("搭", Offset(w / 2, h * .46f), w * .56f, InkGold, paint)
            boardText("百", Offset(w / 2, h * .82f), w * .26f, InkGold, paint, Typeface.DEFAULT)
        }
        TileSuit.SEASON, TileSuit.PLANT, TileSuit.ANIMAL -> {
            val text = when (tile.suit) {
                TileSuit.SEASON -> "春夏秋冬"[tile.rank - 1].toString()
                TileSuit.PLANT -> "梅兰竹菊"[tile.rank - 1].toString()
                else -> "鼠财猫盆"[tile.rank - 1].toString()
            }
            val color = when (tile.suit) { TileSuit.SEASON -> InkGreen; TileSuit.PLANT -> InkRed; else -> InkGold }
            boardText(text, Offset(w / 2, h * .46f), w * .6f, color, paint)
            boardText(tile.rank.toString(), Offset(w * .8f, h * .14f), w * .22f, InkBlue, paint, Typeface.DEFAULT)
            drawLine(color.copy(alpha = .5f), Offset(w * .24f, h * .82f), Offset(w * .76f, h * .82f), w * .04f)
        }
    }
}

private inline fun DrawScope.drawPips(rank: Int, w: Float, h: Float, draw: DrawScope.(Int, Offset, Float) -> Unit) {
    val spots = PIPS[rank - 1]
    val unit = when (rank) { 1 -> w * .3f; 2, 3 -> w * .15f; 4, 5 -> w * .13f; else -> w * .1f }
    val padX = w * .06f; val padY = h * .06f
    for ((i, spot) in spots.withIndex()) draw(i, Offset(padX + spot.first * (w - 2 * padX), padY + spot.second * (h - 2 * padY)), unit)
}
