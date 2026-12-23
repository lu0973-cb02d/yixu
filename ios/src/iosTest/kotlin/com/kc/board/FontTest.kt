package com.kc.board

import kotlin.test.Test
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle

/** Whether every Chinese character the app writes comes out solid: on iOS 27 some bold ones were drawn as mere outlines. */
class FontTest {
    private val fonts = FontCollection().apply { setDefaultFontManager(FontMgr.default) }
    private val sheet = Surface.makeRasterN32Premul(96, 110)
    private val pixels = Bitmap().apply { allocN32Pixels(96, 110) }

    private fun style(weight: Int) = FontStyle(weight, FontWidth.NORMAL, FontSlant.UPRIGHT)

    /** How much ink [text] leaves, written as Compose writes it. */
    private fun ink(text: String, weight: Int, families: Array<String>, size: Float): Long {
        val letters = TextStyle().apply { fontSize = size; fontStyle = style(weight); fontFamilies = families; color = 0xff000000.toInt() }
        val line = ParagraphBuilder(ParagraphStyle(), fonts).pushStyle(letters).addText(text).popStyle().build().layout(96f)
        sheet.canvas.clear(-1); line.paint(sheet.canvas, 4f, 4f)
        sheet.readPixels(pixels, 0, 0)
        val bytes = checkNotNull(pixels.readPixels())
        line.close()
        var sum = 0L
        for (i in bytes.indices step 4) sum += 255 - (bytes[i].toInt() and 255)
        return sum
    }

    @Test fun boldCharactersAreSolid() {
        for (weight in listOf(400, 500, 600, 700)) {
            val other = FontMgr.default.matchFamilyStyleCharacter(null, style(weight), arrayOf("zh-Hans"), '建'.code)
            val named = FontMgr.default.matchFamilyStyle("PingFang SC", style(weight))
            println("FONT $weight: by itself ${other?.familyName} ${other?.fontStyle?.weight} ${other?.variationAxes?.map { it.tag }} ${other?.variations?.map { it.toString() }}; by name ${named?.familyName} ${named?.fontStyle?.weight} ${named?.variations?.map { it.toString() }}")
        }
        for ((name, families) in listOf("system" to arrayOf(".AppleSystemUIFont"), "system, PingFang" to arrayOf(".AppleSystemUIFont", "PingFang SC"), "PingFang" to arrayOf("PingFang SC")))
            for (weight in listOf(600, 700)) for (size in listOf(33f, 36f, 39f, 42f, 45f, 48f, 51f, 54f, 60f, 66f)) {
                val hollow = CHARACTERS.filter { ink(it.toString(), weight, families, size) < .97 * ink(it.toString(), 400, families, size) }
                println("HOLLOW $name $weight ${size.toInt()} px: ${hollow.length} $hollow")
            }
    }

    private companion object {
        // From the app's own texts.
        const val CHARACTERS =
            "一七三上下不与专且两个中为主么义之乙九也习书买了争二于云互五交产享亮人什仅今仍从仕他付代令以们件任份众优会传但位低何余作" +
            "你使例供依保信修倍候借值偏做停健像允充先光克免兑入全八公六共关兵其兼内册再冒写军农冲决净准减凑几凭出击分切列则刚创初删判" +
            "利别到制刷前剩剪副力功加务动助励包化匹十午半卒单占印即厂厅历压原参叉及友双反发取变叙叠口句另只叫可台史右号吃各合同名后向" +
            "吗否含听启告员命和响唬商善器四回因园困固国图圈在地场址均坐块型域塞填增墨士声处备复外多夜够大天太失头夺奖好如妥始子字存它" +
            "安完定实宣室宫家容密对寻导封将將小少尚尝就尽局展属山川州工左己已帅希帥带席常幅平并广庄序应底废度座建开异弃弈式张弱弹强归" +
            "当录影待很得循德心必忘忙快忽态思总恢息恰悔想意感慎慢戏成我或战户房所手才扑打扣执扫找把投抢护报抵押拆拒拖拟择括拿持指按挡" +
            "捉换据掉排接控推掷描提搜摊撞撤播操支收改攻放效敌散数整文斗料斜断新方施旁旋无日旧早时明星春是昵显晚普景晴暂暗更替最月有朋" +
            "服望期未本术机杀权束条来杰松板析枚果架查标校样核格桃框桌档梅检棋楚模横次止正此步死每比毙民水求池没河沿法注洗流浅测浮消深" +
            "混添清游源满漢炮炸点热爆爽片版牌牙状独率玉王玩环现理生用田由甲申电界留略登白的皇监盘目盲直相看真眼着知码砲确示禁离种秒积" +
            "称移程稍稳空突立竖端竹符第等答策筹签算管箭箱类粘精糊系索累繁红约纸纹线练组终经绑结绕给络绝统继绪续维绿编缩缺网罚置署翻考" +
            "者而耗联聚背胜能脑腿自至致航般色节芦花若荐获落葫蓝藏虚行补表被裁装要见观规视览角解触言警计订认让议记许设访证评识诈诉诊试" +
            "该误请读谁调谨象豹负败账贴贵费资赔赛赢走起超越足跟路跳蹩身車车转轮软轻较辅辑输边达过近返还这进远违连退送适选透逐递途通速" +
            "逼道避邀那邮邻部都配释里重量金针钟链销锁错锦键长门闭问间闷阅队防阶阻附降限除险随隐隔难雅零需震青非靠面靴音页顶项顺须预领" +
            "频题额风飞饱首馬马验骰高鹤黄黑默"
    }
}
