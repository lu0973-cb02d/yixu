package com.kc.board.online

import android.content.Context
import com.kc.board.net.ComputerPace
import com.kc.board.net.RoomLevel
import com.kc.board.shared.table.TableGame
import org.json.JSONObject

/** A room the server hosts, as returned by `POST /rooms` and `GET /rooms/{code}`. */
internal data class OnlineRoom(val code: String, val instance: String, val game: TableGame, val seats: Int, val members: Int, val rules: String)

internal object OnlineRooms {
    /** [ai]: a server model id for the computer-filled seats (charged to this account), or null for the built-in computer. */
    suspend fun create(context: Context, game: TableGame, seats: Int, rules: String, fill: Boolean, pace: ComputerPace, ai: String? = null): OnlineRoom {
        val body = JSONObject().put("game", game.name).put("seats", seats).put("fill", fill).put("pace", pace.name)
        if (ai != null && fill) body.put("ai", ai)
        if (rules.isNotEmpty()) body.put("rules", rules)
        val room = try { OnlineApi.call(context, "POST", "/rooms", body) } catch (e: OnlineException) {
            // A server before 2.2.0 does not know these games and rules, and says only that something is wrong with them.
            if (e.code != "bad_game" && e.code != "bad_rules" || RoomLevel.of(game, rules) == 0) throw e
            throw OnlineException(e.code, "服务器还是旧版本，开不了这个玩法，升级服务器后才能玩", e.status)
        }
        return parse(room)
    }

    suspend fun find(context: Context, code: String): OnlineRoom = parse(OnlineApi.call(context, "GET", "/rooms/$code"))

    private fun parse(json: JSONObject): OnlineRoom {
        val game = TableGame.entries.find { it.name == json.optString("game") }
            ?: throw OnlineException("bad_room", "这个房间的玩法需要更新弈叙才能加入")
        val code = json.optString("code")
        val instance = json.optString("instance")
        if (!code.matches(Regex("[0-9]{4}")) || !instance.matches(Regex("[a-f0-9]{14}")))
            throw OnlineException("bad_room", "服务器返回的房间信息无效")
        return OnlineRoom(code, instance, game, json.optInt("seats"), json.optInt("members"), json.optString("rules"))
    }
}
