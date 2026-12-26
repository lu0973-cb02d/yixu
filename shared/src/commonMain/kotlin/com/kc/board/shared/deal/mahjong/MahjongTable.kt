package com.kc.board.shared.deal.mahjong

import com.kc.board.shared.deal.DealSession
import com.kc.board.shared.deal.DealText
import com.kc.board.shared.deal.HandResult
import com.kc.board.shared.deal.shuffledWith
import kotlin.random.Random

private const val LOG_LIMIT = 12
private const val NONE = "-"

private const val C_NONE = 0
private const val C_PENDING = 1
private const val C_PASS = 2
private const val C_WIN = 3
private const val C_PENG = 4
private const val C_GANG = 5

internal fun encodeMelds(melds: List<Meld>): String =
    melds.joinToString(";") { "${it.type.ordinal}:${Tile.encodeAll(it.tiles)}:${it.from}" }

internal fun decodeMelds(text: String, allowHiddenGang: Boolean): List<Meld> {
    if (text.isEmpty()) return emptyList()
    return text.split(';').map { part ->
        val p = part.split(':')
        require(p.size == 3)
        val type = MeldType.entries[p[0].toInt()]
        val tiles = requireNotNull(Tile.decodeAll(p[1]))
        val from = p[2].toInt()
        require(from in -1..3 && tiles.none { it.isFlower })
        when (type) {
            MeldType.PENG -> require(tiles.size == 3 && tiles.toSet().size == 1 && from >= 0)
            MeldType.MING_GANG -> require(tiles.size == 4 && tiles.toSet().size == 1 && from >= 0)
            MeldType.BU_GANG -> require(tiles.size == 4 && tiles.toSet().size == 1)
            MeldType.AN_GANG -> require((tiles.size == 4 && tiles.toSet().size == 1) || (allowHiddenGang && tiles.size == 1))
        }
        Meld(type, tiles, from)
    }
}

/**
 * 苏州麻将牌桌（固定 4 座）。规则取舍：
 * - 牌墙从头摸、从尾补；牌墙为 0 且需要摸牌（含杠后补牌）时荒庄；牌墙为空时不能杠。
 * - 不实现抢杠胡：补杠直接成立。
 * - 起胡只比较 硬花 + 软花（不含底花与牌型加花），门清（含七对）不受限制。
 * - 补花后摸到的牌自摸也算「杠开」（规则文档：补花或杠后补牌自摸）。
 * - 碰牌后（没有摸牌）不能自摸，也不能杠；庄家首轮 14 张可以直接自摸。
 */
class MahjongTable private constructor(
    val rules: MahjongRules,
    private val random: Random,
    initialWall: List<Tile>?,
    firstDealer: Int?,
    firstDice: List<Int>?,
    restore: Boolean,
) : DealSession {

    constructor(rules: MahjongRules, random: Random) : this(rules, random, null, null, null, false)

    override val seats: Int = 4

    private var rev = 0
    private var handNo = 1
    private var phase = MahjongPhase.TURN
    private var dealer = 0
    private var dice: List<Int> = listOf(1, 1)
    private var baozi = false

    private val wall = ArrayDeque<Tile>()
    private val hands = Array(4) { mutableListOf<Tile>() }
    private var drawn: Tile? = null
    private val flowers = Array(4) { mutableListOf<Tile>() }
    private val melds = Array(4) { mutableListOf<Meld>() }
    private val discards = Array(4) { mutableListOf<Tile>() }
    private var active = -1
    private var lastDiscard: Tile? = null
    private val claims = IntArray(4)
    private var winTurn = false
    private var kai = false
    private var latest = -1
    private var winTile: Tile? = null

    private val balances = IntArray(4)
    private val ready = BooleanArray(4)
    private var winners: List<Int> = emptyList()
    private var selfDrawnWin = false
    private var discarderSeat = -1
    private var breakdown: List<String> = emptyList()
    private var lastResults: List<Int> = emptyList()
    private var settlement: HandResult? = null
    private val log = mutableListOf<String>()

    override val revision: Int get() = rev

    init {
        if (!restore) {
            dealer = firstDealer ?: random.nextInt(4)
            deal(initialWall, firstDice)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun label(seat: Int) = "${seat + 1} 号位"

    private fun note(text: String) {
        log += text
        while (log.size > LOG_LIMIT) log.removeAt(0)
    }

    private fun concealedOf(seat: Int): List<Tile> {
        val d = drawn
        return if (seat == active && d != null) (hands[seat] + d).sorted() else hands[seat].toList()
    }

    private fun foldDrawn() {
        val d = drawn ?: return
        hands[active].add(d)
        hands[active].sort()
        drawn = null
    }

    private fun deal(tiles: List<Tile>?, diceValues: List<Int>?) {
        val set = tiles ?: Tile.set().shuffledWith(random)
        dice = diceValues ?: listOf(random.nextInt(6) + 1, random.nextInt(6) + 1)
        baozi = rules.baozi && dice[0] == dice[1]
        wall.clear()
        wall.addAll(set)
        for (s in 0 until 4) {
            hands[s].clear(); flowers[s].clear(); melds[s].clear(); discards[s].clear()
            repeat(if (s == dealer) 14 else 13) { hands[s].add(wall.removeFirst()) }
        }
        for (s in 0 until 4) {
            while (hands[s].any { it.isFlower }) {
                val fl = hands[s].filter { it.isFlower }
                hands[s].removeAll { it.isFlower }
                flowers[s].addAll(fl)
                repeat(fl.size) { hands[s].add(wall.removeLast()) }
            }
            hands[s].sort()
            if (flowers[s].isNotEmpty()) note("${label(s)} 补花 ${flowers[s].size} 张")
        }
        drawn = null
        claims.fill(C_NONE)
        ready.fill(false)
        winners = emptyList(); selfDrawnWin = false; discarderSeat = -1; breakdown = emptyList(); lastResults = emptyList()
        lastDiscard = null
        latest = -1
        winTile = null
        phase = MahjongPhase.TURN
        active = dealer
        winTurn = true
        kai = false
        note("第 $handNo 手，${label(dealer)} 坐庄，骰子 ${dice[0]} ${dice[1]}${if (baozi) "，豹子" else ""}")
    }

    /** Starts [seat]'s turn with a draw from the front (or the tail for a replacement); false when the wall ran out. */
    private fun beginTurn(seat: Int, fromTail: Boolean) {
        var fromReplacement = fromTail
        fun take(tail: Boolean): Tile? = if (wall.isEmpty()) null else if (tail) wall.removeLast() else wall.removeFirst()
        var tile = take(fromTail)
        while (tile != null && tile.isFlower) {
            flowers[seat].add(tile)
            note("${label(seat)} 亮出 ${tile.label} 补花")
            fromReplacement = true
            tile = take(true)
        }
        if (tile == null) { exhaust(); return }
        active = seat
        drawn = tile
        phase = MahjongPhase.TURN
        winTurn = true
        kai = fromReplacement
        lastDiscard = null
        claims.fill(C_NONE)
    }

    private fun finishHand(winnerSeats: List<Int>, self: Boolean, discarder: Int, deltas: List<Int>, lines: List<String>, summary: String) {
        foldDrawn()
        phase = MahjongPhase.SETTLED
        active = -1
        lastDiscard = null
        claims.fill(C_NONE)
        winners = winnerSeats
        selfDrawnWin = self
        discarderSeat = discarder
        breakdown = lines
        for (i in 0 until 4) balances[i] += deltas[i]
        lastResults = deltas
        ready.fill(false)
        settlement = HandResult(handNo, deltas, summary)
    }

    private fun exhaust() {
        drawn = null
        note("牌墙摸完，荒庄，${label(dealer)} 连庄")
        finishHand(emptyList(), false, -1, List(4) { 0 }, emptyList(), "第 $handNo 手：荒庄，${label(dealer)} 连庄")
    }

    private fun evalWin(seat: Int, extra: Tile?, self: Boolean): MahjongScore? {
        val c = if (extra != null) (hands[seat] + extra).sorted() else concealedOf(seat)
        val sc = MahjongHands.score(c, melds[seat], flowers[seat].size, self, self && kai, extra, rules) ?: return null
        return sc.takeIf { it.reaches(rules.threshold, self) }
    }

    private fun gangOptions(seat: Int): List<Tile> {
        // Only a turn that began with a draw (or the deal) may gang: after a 碰 one has to throw a tile first.
        if (wall.isEmpty() || !winTurn) return emptyList()
        val c = concealedOf(seat)
        return c.distinct().filter { t ->
            c.count { it == t } == 4 || melds[seat].any { it.type == MeldType.PENG && it.tiles.first() == t }
        }
    }

    private fun claimOptions(seat: Int, tile: Tile): Triple<Boolean, Boolean, Boolean> {
        val n = hands[seat].count { it == tile }
        return Triple(evalWin(seat, tile, false) != null, n >= 2, n >= 3 && wall.isNotEmpty())
    }

    private fun removeFromHand(seat: Int, tile: Tile, n: Int) {
        repeat(n) { hands[seat].remove(tile) }
    }

    private fun applyDiscard(seat: Int, tile: Tile) {
        foldDrawn()
        hands[seat].remove(tile)
        discards[seat].add(tile)
        lastDiscard = tile
        latest = seat
        winTurn = false
        kai = false
        note("${label(seat)} 打出 ${tile.label}")
        claims.fill(C_NONE)
        var any = false
        for (s in 0 until 4) {
            if (s == seat) continue
            val (w, p, g) = claimOptions(s, tile)
            if (w || p || g) { claims[s] = C_PENDING; any = true }
        }
        if (any) phase = MahjongPhase.CLAIM else beginTurn((seat + 1) % 4, false)
    }

    private fun applyGang(seat: Int, tile: Tile) {
        foldDrawn()
        val c = hands[seat].count { it == tile }
        if (c == 4) {
            removeFromHand(seat, tile, 4)
            melds[seat].add(Meld(MeldType.AN_GANG, List(4) { tile }, -1))
            note("${label(seat)} 暗杠 ${tile.label}")
        } else {
            removeFromHand(seat, tile, 1)
            val i = melds[seat].indexOfFirst { it.type == MeldType.PENG && it.tiles.first() == tile }
            melds[seat][i] = Meld(MeldType.BU_GANG, List(4) { tile }, -1)
            note("${label(seat)} 补杠 ${tile.label}")
        }
        beginTurn(seat, true)
    }

    private fun payFlowers(total: Int): Int = if (rules.capFlowers > 0) minOf(total, rules.capFlowers) else total

    private fun settleWin(winnerSeats: List<Int>, self: Boolean, discarder: Int) {
        val deltas = MutableList(4) { 0 }
        val lines = mutableListOf<String>()
        // For the score sheet: a part for each winner, as at the other card tables, where the evening's report looks for hands.
        val won = mutableListOf<String>()
        val mult = if (baozi) 2 else 1
        winTile = if (self) drawn else discardTile(discarder)
        for (w in winnerSeats) {
            val sc = requireNotNull(if (self) evalWin(w, null, true) else evalWin(w, discardTile(discarder), false))
            val capped = payFlowers(sc.total)
            val amount = capped * rules.pointPerFlower * mult
            if (self) {
                for (o in 0 until 4) if (o != w) { deltas[o] -= amount; deltas[w] += amount }
            } else {
                deltas[discarder] -= amount; deltas[w] += amount
            }
            val parts = buildList {
                add("底花 ${sc.base}")
                if (sc.hard > 0) add(if (sc.sevenPairs) "硬花 ${sc.hard / 2}×2" else "硬花 ${sc.hard}")
                if (sc.soft > 0) add("软花 ${sc.soft}")
                for ((name, v) in sc.extras) add("$name $v")
            }
            val totalText = if (sc.daDiaoChe) "${sc.subtotal} 花 × 2（大吊车）= ${sc.total} 花" else "${sc.total} 花"
            val extra = buildList {
                if (capped < sc.total) add("封顶 ${rules.capFlowers} 花")
                if (mult > 1) add("豹子 ×2")
            }
            val pay = if (self) "每家付 $amount 分" else "${label(discarder)} 放冲付 $amount 分"
            lines += "${label(w)}：${parts.joinToString(" + ")} = $totalText · $pay" +
                if (extra.isEmpty()) "" else "（${extra.joinToString("、")}）"
            note("${label(w)} ${if (self) "自摸" else "胡 ${label(discarder)} 的牌"}，${sc.total} 花")
            won += "${label(w)} ${if (self) "自摸" else "胡"} ${sc.total} 花" + if (sc.extras.isEmpty()) "" else sc.extras.joinToString("、", "（", "）") { it.first }
        }
        if (!self) won += "${label(discarder)} 放冲"
        val summary = "第 $handNo 手：" + won.joinToString("；")
        finishHand(winnerSeats, self, discarder, deltas, lines, summary)
    }

    private fun discardTile(discarder: Int): Tile = discards[discarder].last()

    private fun resolveClaims() {
        // 胡 comes before 碰 and 杠, so only those who could still say 胡 are waited for; and where one win is all there is,
        // only those of them who sit nearer to the discarder.
        val order = (1..3).map { (active + it) % 4 }
        val said = order.filter { claims[it] == C_WIN }
        val mayStill = order.filter { claims[it] == C_PENDING && evalWin(it, lastDiscard, false) != null }
        if (said.isNotEmpty()) {
            val winSeats = if (rules.multiWin) said else said.take(1)
            if (mayStill.none { rules.multiWin || order.indexOf(it) < order.indexOf(winSeats[0]) }) { settleWin(winSeats, false, active); return }
        }
        if (claims.any { it == C_PENDING }) return
        val taker = (1..3).map { (active + it) % 4 }.firstOrNull { claims[it] == C_PENG || claims[it] == C_GANG }
        val tile = requireNotNull(lastDiscard)
        if (taker == null) { beginTurn((active + 1) % 4, false); return }
        val from = active
        val kind = claims[taker]
        discards[from].removeAt(discards[from].lastIndex)
        claims.fill(C_NONE)
        lastDiscard = null
        latest = -1
        if (kind == C_GANG) {
            removeFromHand(taker, tile, 3)
            melds[taker].add(Meld(MeldType.MING_GANG, List(4) { tile }, from))
            note("${label(taker)} 杠 ${label(from)} 的 ${tile.label}")
            active = taker
            beginTurn(taker, true)
        } else {
            removeFromHand(taker, tile, 2)
            melds[taker].add(Meld(MeldType.PENG, List(3) { tile }, from))
            note("${label(taker)} 碰 ${label(from)} 的 ${tile.label}")
            active = taker
            drawn = null
            phase = MahjongPhase.TURN
            winTurn = false
            kai = false
        }
    }

    private fun nextDealer(): Int = when {
        winners.isEmpty() -> dealer
        winners.size == 1 -> winners[0]
        else -> discarderSeat
    }

    private fun startNextHand() {
        handNo++
        dealer = nextDealer()
        deal(null, null)
    }

    // ---------------------------------------------------------------- DealSession

    override fun waiting(): Set<Int> = when (phase) {
        MahjongPhase.TURN -> setOf(active)
        MahjongPhase.CLAIM -> (0 until 4).filter { claims[it] == C_PENDING }.toSet()
        MahjongPhase.SETTLED -> (0 until 4).filter { !ready[it] }.toSet()
    }

    internal fun isLegal(seat: Int, move: MahjongMove): Boolean {
        if (seat !in 0 until 4) return false
        val pending = phase == MahjongPhase.CLAIM && claims[seat] == C_PENDING
        return when (move) {
            is MahjongMove.Discard -> phase == MahjongPhase.TURN && seat == active && move.tile in concealedOf(seat)
            MahjongMove.Win -> when (phase) {
                MahjongPhase.TURN -> seat == active && winTurn && evalWin(seat, null, true) != null
                MahjongPhase.CLAIM -> pending && evalWin(seat, lastDiscard, false) != null
                MahjongPhase.SETTLED -> false
            }
            MahjongMove.Peng -> pending && hands[seat].count { it == lastDiscard } >= 2
            is MahjongMove.Gang -> when (phase) {
                MahjongPhase.TURN -> seat == active && move.tile in gangOptions(seat)
                MahjongPhase.CLAIM -> pending && move.tile == lastDiscard && claimOptions(seat, move.tile).third
                MahjongPhase.SETTLED -> false
            }
            MahjongMove.Pass -> pending
            MahjongMove.Next -> phase == MahjongPhase.SETTLED && !ready[seat]
        }
    }

    override fun act(seat: Int, move: String): Boolean {
        val m = MahjongMove.decode(move) ?: return false
        if (!isLegal(seat, m)) return false
        when (m) {
            is MahjongMove.Discard -> applyDiscard(seat, m.tile)
            MahjongMove.Win -> if (phase == MahjongPhase.TURN) settleWin(listOf(seat), true, -1) else { claims[seat] = C_WIN; resolveClaims() }
            MahjongMove.Peng -> { claims[seat] = C_PENG; resolveClaims() }
            is MahjongMove.Gang -> if (phase == MahjongPhase.TURN) applyGang(seat, m.tile) else { claims[seat] = C_GANG; resolveClaims() }
            MahjongMove.Pass -> { claims[seat] = C_PASS; resolveClaims() }
            MahjongMove.Next -> {
                ready[seat] = true
                if (ready.all { it }) startNextHand()
            }
        }
        rev++
        return true
    }

    override fun takeSettlement(): HandResult? = settlement.also { settlement = null }

    override fun adjustBalance(seat: Int, delta: Int): Boolean {
        if (seat !in 0 until 4) return false
        balances[seat] = (balances[seat].toLong() + delta).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        rev++
        return true
    }

    override fun balance(seat: Int): Int = balances[seat]

    override val betweenHands: Boolean get() = phase == MahjongPhase.SETTLED

    override fun timeoutMove(seat: Int): String? {
        if (seat !in 0 until 4) return null
        return when (phase) {
            MahjongPhase.TURN -> if (seat == active) MahjongMove.Discard(drawn ?: hands[seat].last()).encode() else null
            MahjongPhase.CLAIM -> if (claims[seat] == C_PENDING) MahjongMove.Pass.encode() else null
            MahjongPhase.SETTLED -> if (!ready[seat]) MahjongMove.Next.encode() else null
        }
    }

    override fun computerMove(seat: Int, level: Int, random: Random): String? {
        if (seat !in 0 until 4 || seat !in waiting()) return null
        val move = MahjongComputer.decide(buildView(seat), level.coerceIn(0, 2), random)
        if (move != null && isLegal(seat, move)) return move.encode()
        return timeoutMove(seat)
    }

    // ---------------------------------------------------------------- view

    internal fun buildView(viewer: Int): MahjongView {
        val settled = phase == MahjongPhase.SETTLED
        val isPlayer = viewer in 0 until 4
        val seatViews = (0 until 4).map { s ->
            val count = hands[s].size + (if (s == active && drawn != null) 1 else 0)
            val revealed: List<Tile>? = when {
                !settled -> null
                winners.isEmpty() -> hands[s].sorted()
                s in winners -> (hands[s] + (if (selfDrawnWin) emptyList() else listOf(discardTile(discarderSeat)))).sorted()
                else -> null
            }
            MahjongSeatView(
                seat = s,
                score = balances[s],
                dealer = s == dealer,
                flowers = flowers[s].toList(),
                melds = melds[s].map { m ->
                    if (m.type == MeldType.AN_GANG && s != viewer) Meld(m.type, listOf(m.tiles.first()), m.from) else m
                },
                handCount = count,
                discards = discards[s].toList(),
                revealed = revealed,
                ready = settled && ready[s],
            )
        }
        val showDrawn = isPlayer && phase == MahjongPhase.TURN && viewer == active
        val mine = if (isPlayer) hands[viewer].sorted() else emptyList()
        val own = if (isPlayer) concealedOf(viewer) else emptyList()
        val actions = mutableListOf<MahjongMove>()
        if (isPlayer) when (phase) {
            MahjongPhase.TURN -> if (viewer == active) {
                own.distinct().forEach { actions += MahjongMove.Discard(it) }
                gangOptions(viewer).forEach { actions += MahjongMove.Gang(it) }
                if (winTurn && evalWin(viewer, null, true) != null) actions += MahjongMove.Win
            }
            MahjongPhase.CLAIM -> if (claims[viewer] == C_PENDING) {
                val t = requireNotNull(lastDiscard)
                val (w, p, g) = claimOptions(viewer, t)
                if (w) actions += MahjongMove.Win
                if (p) actions += MahjongMove.Peng
                if (g) actions += MahjongMove.Gang(t)
                actions += MahjongMove.Pass
            }
            MahjongPhase.SETTLED -> if (!ready[viewer]) actions += MahjongMove.Next
        }
        val waits = if (isPlayer && !settled && own.size + 3 * melds[viewer].size == 13)
            MahjongHands.waits(own, melds[viewer], rules) else emptyList()
        return MahjongView(
            rules = rules,
            viewer = viewer,
            revision = rev,
            hand = handNo,
            phase = phase,
            seats = seatViews,
            myHand = if (showDrawn) mine else own,
            drawn = if (showDrawn) drawn else null,
            wallRemaining = wall.size,
            dice = dice,
            baozi = baozi,
            active = if (settled) -1 else active,
            lastDiscard = if (phase == MahjongPhase.CLAIM) lastDiscard else null,
            actions = actions,
            waits = waits,
            log = log.toList(),
            winners = if (settled) winners else emptyList(),
            selfDrawn = settled && selfDrawnWin,
            discarder = if (settled) discarderSeat else -1,
            breakdown = if (settled) breakdown else emptyList(),
            lastResults = if (settled) lastResults else emptyList(),
            latest = latest,
            winTile = if (settled) winTile else null,
        )
    }

    override fun view(viewer: Int): String = buildView(viewer).encode()

    // ---------------------------------------------------------------- save / restore

    override fun encode(): String {
        val w = DealText.Writer().raw("MJT1").text(rules.encode()).int(rev).int(handNo).int(phase.ordinal).int(dealer)
            .ints(dice).bool(baozi).raw(Tile.encodeAll(wall.toList()))
        for (s in 0 until 4) {
            w.raw(Tile.encodeAll(hands[s])).raw(encodeMelds(melds[s])).raw(Tile.encodeAll(flowers[s])).raw(Tile.encodeAll(discards[s]))
        }
        w.raw(drawn?.encode() ?: NONE).int(active).raw(lastDiscard?.encode() ?: NONE).ints(claims.toList())
            .bool(winTurn).bool(kai).int(latest).raw(winTile?.encode() ?: NONE).ints(balances.toList()).ints(ready.map { if (it) 1 else 0 })
        w.ints(winners).bool(selfDrawnWin).int(discarderSeat).ints(lastResults)
        w.int(breakdown.size)
        for (b in breakdown) w.text(b)
        val st = settlement
        w.bool(st != null).int(st?.hand ?: 0).ints(st?.deltas ?: emptyList()).text(st?.summary ?: "")
        w.int(log.size)
        for (l in log) w.text(l)
        return w.toString()
    }

    companion object {
        /**
         * A table whose first hand uses [wall] (152 tiles, the full set in any order) and [dealer]; for tests and replays.
         * Seats 0..3 take 13 tiles each (the dealer 14) from the front in seat order, then flowers are replaced in seat
         * order from the tail; draws come from the front, replacements from the tail.
         */
        fun withWall(
            rules: MahjongRules,
            wall: List<Tile>,
            dealer: Int,
            dice: List<Int> = listOf(1, 2),
            random: Random = Random(20240601),
        ): MahjongTable {
            require(dealer in 0..3 && dice.size == 2 && dice.all { it in 1..6 })
            require(wall.size == 152 && wall.sorted() == Tile.set().sorted())
            return MahjongTable(rules, random, wall, dealer, dice, false)
        }

        fun decode(text: String, random: Random): MahjongTable? = runCatching {
            val r = DealText.Reader(text)
            require(r.raw() == "MJT1")
            val rules = requireNotNull(MahjongRules.decode(r.text()))
            val t = MahjongTable(rules, random, null, null, null, true)
            t.rev = r.int(0..Int.MAX_VALUE)
            t.handNo = r.int(1..Int.MAX_VALUE)
            t.phase = MahjongPhase.entries[r.int(0..MahjongPhase.entries.lastIndex)]
            t.dealer = r.int(0..3)
            val dc = r.ints()
            require(dc.size == 2 && dc.all { it in 1..6 })
            t.dice = dc
            t.baozi = r.bool()
            t.wall.addAll(requireNotNull(Tile.decodeAll(r.raw())))
            for (s in 0 until 4) {
                t.hands[s].addAll(requireNotNull(Tile.decodeAll(r.raw())))
                t.melds[s].addAll(decodeMelds(r.raw(), false))
                t.flowers[s].addAll(requireNotNull(Tile.decodeAll(r.raw())))
                t.discards[s].addAll(requireNotNull(Tile.decodeAll(r.raw())))
            }
            t.drawn = r.raw().let { if (it == NONE) null else requireNotNull(Tile.decode(it)) }
            t.active = r.int(-1..3)
            t.lastDiscard = r.raw().let { if (it == NONE) null else requireNotNull(Tile.decode(it)) }
            val cl = r.ints()
            require(cl.size == 4 && cl.all { it in C_NONE..C_GANG })
            cl.forEachIndexed { i, v -> t.claims[i] = v }
            t.winTurn = r.bool()
            t.kai = r.bool()
            t.latest = r.int(-1..3)
            t.winTile = r.raw().let { if (it == NONE) null else requireNotNull(Tile.decode(it)) }
            val bal = r.ints()
            require(bal.size == 4)
            bal.forEachIndexed { i, v -> t.balances[i] = v }
            val rd = r.ints()
            require(rd.size == 4 && rd.all { it == 0 || it == 1 })
            rd.forEachIndexed { i, v -> t.ready[i] = v == 1 }
            t.winners = r.ints()
            require(t.winners.all { it in 0..3 } && t.winners.toSet().size == t.winners.size)
            t.selfDrawnWin = r.bool()
            t.discarderSeat = r.int(-1..3)
            t.lastResults = r.ints()
            require(t.lastResults.isEmpty() || (t.lastResults.size == 4 && t.lastResults.sum() == 0))
            val bn = r.int(0..4)
            t.breakdown = List(bn) { r.text() }
            val has = r.bool()
            val sHand = r.int(0..Int.MAX_VALUE)
            val sDeltas = r.ints()
            val sSummary = r.text()
            if (has) {
                require(sDeltas.size == 4)
                t.settlement = HandResult(sHand, sDeltas, sSummary)
            }
            val logN = r.int(0..LOG_LIMIT)
            repeat(logN) { t.log += r.text() }
            r.end()

            // consistency: every tile of the set is in exactly one place
            val everything = t.wall + t.hands.flatMap { it } + listOfNotNull(t.drawn) +
                t.flowers.flatMap { it } + t.melds.flatMap { ms -> ms.flatMap { it.tiles } } + t.discards.flatMap { it }
            require(everything.size == 152 && everything.sorted() == Tile.set().sorted())
            require(t.hands.all { h -> h.none { it.isFlower } && h == h.sorted() })
            require(t.flowers.all { f -> f.all { it.isFlower } })
            require(t.discards.all { d -> d.none { it.isFlower } })
            for (s in 0 until 4) {
                val n = t.hands[s].size + (if (s == t.active && t.drawn != null) 1 else 0) + 3 * t.melds[s].size
                require(n in 13..14)
            }
            when (t.phase) {
                MahjongPhase.TURN -> {
                    require(t.active in 0..3 && t.claims.all { it == C_NONE } && t.lastDiscard == null)
                    val n = t.hands[t.active].size + (if (t.drawn != null) 1 else 0) + 3 * t.melds[t.active].size
                    require(n == 14)
                    require((0 until 4).all { it == t.active || t.hands[it].size + 3 * t.melds[it].size == 13 })
                }
                MahjongPhase.CLAIM -> {
                    require(t.active in 0..3 && t.drawn == null)
                    val ld = requireNotNull(t.lastDiscard)
                    require(t.discards[t.active].lastOrNull() == ld)
                    require(t.claims[t.active] == C_NONE && t.claims.any { it == C_PENDING })
                    require((0 until 4).all { t.hands[it].size + 3 * t.melds[it].size == 13 })
                }
                MahjongPhase.SETTLED -> {
                    require(t.active == -1 && t.drawn == null && t.lastDiscard == null && t.lastResults.size == 4)
                    require(t.claims.all { it == C_NONE })
                    if (t.winners.isNotEmpty() && !t.selfDrawnWin) {
                        require(t.discarderSeat in 0..3 && t.discards[t.discarderSeat].isNotEmpty())
                    }
                }
            }
            t
        }.getOrNull()
    }
}
