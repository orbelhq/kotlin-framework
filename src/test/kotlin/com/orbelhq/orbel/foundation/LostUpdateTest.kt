package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.data.Table
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.http.Precondition
import com.orbelhq.orbel.http.Versioned
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.onEach
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals

@Serializable
data class Page(
    val text: String,
    override val version: Long = 1,
    val id: Long = 0,
) : Versioned

@Serializable
data class WritePage(
    val text: String,
)

class LostUpdateTest {
    private suspend fun clientOf(database: Database): TestClient {
        database.execute("CREATE TABLE pages (id ${database.dialect.idType()}, text VARCHAR(50) NOT NULL, version BIGINT NOT NULL)")
        val app = OrbelApp(Config(database = database.config, logger = Journal()))
        val pages = app.table<Page, Long>("pages")
        app.version(1, routesOf(pages))
        pages.create(Page("Draft"))
        return TestClient(app.build().also { it.open() })
    }

    private fun routesOf(pages: Table<Page, Long>) =
        routes {
            get("/pages/{id:int}") { handle { id: Long -> pages.find(id) } }
            patch("/pages/{id:int}") {
                handle { id: Long, sent: WritePage, precondition: Precondition ->
                    pages.update(id, { precondition.version(it.version) }) { it.copy(text = sent.text, version = it.version + 1) }
                }
            }
        }

    @TestFactory
    fun `lets one of twenty changes made from the same version win`() =
        onEach { database ->
            val client = clientOf(database)
            val tag = client.get("/v1/pages/1").headers["ETag"].orEmpty()
            val statuses =
                withContext(Dispatchers.Default) {
                    List(20) { async { client.patch("/v1/pages/1", """{"text": "$it"}""", "If-Match" to tag).status } }.awaitAll()
                }
            assertEquals(mapOf(200 to 1, 412 to 19), statuses.groupingBy { it }.eachCount())
            assertEquals("\"2\"", client.get("/v1/pages/1").headers["ETag"])
        }
}
