package com.kc.board.server

import com.kc.board.shared.ai.AiAssist
import com.kc.board.shared.ai.AiTokenMode
import java.io.IOException
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlin.test.*

class AiQuotaTest {
    private val model = AiModelSettings("a", "A", "http://127.0.0.1/v1", "one", null, AiAssist.NONE, 1)
    private val req = AiMoveReq("a", "XIANGQI", "KB2|XIANGQI|2")
    private val now = AtomicLong(Instant.parse("2026-12-30T15:59:59Z").toEpochMilli())
    private val zone = ZoneId.of("Asia/Shanghai")
    private val calls = AtomicInteger()
    private val valid = AiTransport { _, _ -> calls.incrementAndGet(); """{"choice":1}""" }

    private fun Database.user(name: String = "case1") = assertNotNull(createMember(name, name, now.get())).id
    private fun service(db: Database, t: AiTransport = valid, models: List<AiModelSettings> = listOf(model)) =
        AiService(AiSettings(models, maxConcurrent = 1), db, t, now::get, zone)
    private fun AiService.left(user: Long, id: String = model.id) = list(user).models.single { it.id == id }.remaining

    private fun disk(block: (String) -> Unit) {
        val file = Files.createTempFile("ai-quota-", ".db")
        try { block(file.toString()) } finally { Files.deleteIfExists(file) }
    }

    @Test fun migratesPublicV5AndRetainsModelsAndUsageOnReopen() = disk { path ->
        // Minimal public v5 fixture with an invite-code member, a saved model and a custom sticker.
        DriverManager.getConnection("jdbc:sqlite:$path").use { conn ->
            conn.createStatement().use {
                it.execute("CREATE TABLE schema_version(version INTEGER NOT NULL)")
                it.execute("INSERT INTO schema_version VALUES(5)")
                it.execute("""CREATE TABLE users(id INTEGER PRIMARY KEY, username TEXT COLLATE NOCASE,
                    pwd_hash TEXT, email TEXT, nickname TEXT, avatar INTEGER, created_at INTEGER, photo TEXT)""")
                it.execute("INSERT INTO users VALUES(42,'member','!',NULL,'Member',0,0,NULL)")
                it.execute("""CREATE TABLE ai_models(id TEXT PRIMARY KEY, position INTEGER, name TEXT,
                    base_url TEXT, model TEXT, key_enc TEXT, assist TEXT, daily_limit INTEGER,
                    timeout_seconds INTEGER, temperature REAL, max_tokens INTEGER, updated_at INTEGER,
                    updated_by INTEGER, reasoning_effort TEXT)""")
                it.execute("""INSERT INTO ai_models VALUES('saved',0,'old','http://127.0.0.1/v1','old',
                    NULL,'none',1,5,NULL,120,0,42,'low')""")
                it.execute("""CREATE TABLE sticker_files(key TEXT PRIMARY KEY, kind TEXT, width INTEGER,
                    height INTEGER, bytes BLOB, created_at INTEGER)""")
                it.execute("""CREATE TABLE stickers(user_id INTEGER REFERENCES users(id),
                    key TEXT REFERENCES sticker_files(key), added_at INTEGER, PRIMARY KEY(user_id, key))""")
                it.execute("INSERT INTO sticker_files VALUES('sticker','png',1,1,X'00',0)")
                it.execute("INSERT INTO stickers VALUES(42,'sticker',0)")
            }
        }
        Database(path).use { db ->
            assertEquals(6, db.schemaVersion())
            assertEquals(42L, db.findUserByName("MEMBER")?.id)
            assertTrue(db.hasSticker(42, "sticker"))
            val old = db.aiModels().single()
            assertEquals("auto", old.tokenMode)
            assertEquals("low", old.reasoningEffort)
            assertFalse(runBlocking { service(db).move(42, req).fallback })
        }
        Database(path).use { db ->
            val ai = service(db)
            assertEquals(0, ai.left(42))
            assertTrue(runBlocking { ai.move(42, req).fallback })
            assertEquals(1, calls.get())
            now.addAndGet(1_000) // Midnight here, still the same day in UTC.
            assertEquals(1, ai.left(42))
            assertFalse(runBlocking { ai.move(42, req).fallback })
        }
    }

    @Test fun independentAccountsModelsLimitsAndExemptSteps() {
        Database(":memory:").use { db ->
            val a = db.user()
            val b = db.user("case2")
            val ai = service(db, models = listOf(model, model.copy(id = "b"), model.copy(id = "free", dailyLimit = 0)))
            runBlocking {
                assertTrue(ai.move(a, req.copy(state = "invalid")).fallback)
                assertEquals(1, ai.left(a))
                assertFalse(ai.move(a, req).fallback)
                assertTrue(ai.move(a, req).fallback)
                assertEquals(1, ai.left(a, "b"))
                assertFalse(ai.move(a, req.copy(model = "b")).fallback)
                assertFalse(ai.move(b, req).fallback)
                repeat(2) { assertFalse(ai.move(a, req.copy(model = "free")).fallback) }
                assertEquals(-1, ai.left(a, "free"))
                assertEquals(5, calls.get())
                val raised = service(db, models = listOf(model.copy(dailyLimit = 4, name = "New")))
                assertEquals(3, raised.left(a))
                val day = Instant.ofEpochMilli(now.get()).atZone(zone).toLocalDate().toEpochDay()
                assertEquals(mapOf("a" to 1, "b" to 1), db.aiUsage(day, a))
            }
        }
    }

    @Test fun onlyOneCallerCanReserveTheLastStepAcrossConnections() = disk { path ->
        Database(path).use { first ->
            val id = first.user()
            Database(path).use { second ->
                val services = listOf(service(first), service(second))
                val results = runBlocking {
                    val start = CompletableDeferred<Unit>()
                    val work = List(12) { i -> async { start.await(); services[i % 2].move(id, req) } }
                    start.complete(Unit)
                    work.awaitAll()
                }
                assertEquals(1, results.count { !it.fallback })
                assertEquals(11, results.count { it.reason?.contains("用完") == true })
                assertEquals(1, calls.get())
                assertEquals(0, services.last().left(id))
            }
        }
    }

    @Test fun lateRefundCannotReopenTomorrowsSlot() {
        Database(":memory:").use { db ->
            val id = db.user()
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val slow = service(db, AiTransport { _, _ -> started.complete(Unit); finish.await(); throw IOException() })
            runBlocking {
                withTimeout(10_000) {
                    val yesterday = async { slow.move(id, req) }
                    started.await()
                    assertEquals(0, slow.left(id))
                    now.addAndGet(1_000)
                    assertFalse(service(db).move(id, req).fallback)
                    finish.complete(Unit)
                    assertTrue(yesterday.await().fallback)
                    assertEquals(0, slow.left(id))
                    now.addAndGet(-1_000)
                    assertEquals(1, slow.left(id))
                }
            }
        }
    }

    @Test fun cancellationRefundsUnusedReservationsButKeepsAnAnsweredStep() {
        Database(":memory:").use { db ->
            val id = db.user()
            runBlocking {
                for (answered in listOf(false, true)) {
                    val waiting = CompletableDeferred<Unit>()
                    var first = true
                    val ai = service(db, AiTransport { _, _ ->
                        if (answered && first) { first = false; "bad reply" }
                        else { waiting.complete(Unit); awaitCancellation() }
                    })
                    val job = launch { ai.move(id, req) }
                    withTimeout(5_000) { waiting.await() }
                    assertEquals(0, ai.left(id))
                    job.cancelAndJoin()
                    assertEquals(if (answered) 0 else 1, ai.left(id))
                }
            }
        }
    }

    @Test fun connectionTimeoutRefundsResponseTimeoutCountsAndNeitherRetries() {
        Database(":memory:").use { db ->
            val user = db.user()
            for (connect in listOf(true, false)) {
                val ai = service(db, AiTransport { _, _ ->
                    calls.incrementAndGet()
                    if (connect) throw HttpConnectTimeoutException("connect") else throw HttpTimeoutException("response")
                })
                val result = runBlocking { ai.move(user, req) }
                assertTrue(result.fallback && result.reason!!.contains("超时"))
                assertEquals(if (connect) 1 else 0, ai.left(user))
                assertEquals(if (connect) 1 else 2, calls.get())
            }
        }
    }

    @Test fun tokenModeSurvivesOldClientsAndNewService() {
        Database(":memory:").use { db ->
            val user = db.user()
            val store = DbAiModelStore(db, AiKeyCipher(ByteArray(32)))
            val ai = AiService(AiSettings(), db, valid, store = store)
            val form = AiAdminModelReq(name = "A", model = "x", baseUrl = model.baseUrl, tokenMode = "max_completion_tokens")
            val id = ai.save(null, form, user).models.single().id
            ai.save(id, form.copy(name = "B", tokenMode = null), user)
            val reopened = AiService(AiSettings(), db, valid, store = store)
            assertEquals(AiTokenMode.COMPLETION, reopened.model(id)!!.tokenMode)
            assertFailsWith<ApiException> { ai.save(id, form.copy(tokenMode = "unknown"), user) }
        }
    }
}
