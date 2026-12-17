package ireader.testserver

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlin.test.*

class WebTest {
    @Test
    fun legacyLinksAndAssetsAreAvailableWithoutExternalDependencies() = testApplication {
        application {
            configurePlugins()
            configureRouting(ServerWorkspace(targets = emptyList()))
        }
        for (path in listOf("/", "/browse", "/browse/", "/browse/123", "/browse/123/search?q=test",
            "/browse/123/novel?url=book", "/browse/123/read?url=chapter&novel=book")) {
            val page = client.get(path)
            assertEquals(HttpStatusCode.OK, page.status, path)
            assertContains(page.bodyAsText(), "/assets/app.js")
            assertContains(page.headers["Content-Security-Policy"].orEmpty(), "frame-ancestors 'none'")
        }
        for (file in listOf("app.js", "ui.js", "checks.js", "logs.js", "reader.js", "styles.css", "mark.svg")) {
            assertEquals(HttpStatusCode.OK, client.get("/assets/$file").status, file)
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/assets/targets.properties").status)
    }

    @Test
    fun canonicalTargetsUseExactIdentifiersForUnbuiltSources() = testApplication {
        val target = BuildTarget("en/example/en", "Example", "en", "main", "2.9", "9007199254740993")
        application {
            configurePlugins()
            configureRouting(ServerWorkspace(targets = listOf(target)))
        }
        assertContains(client.get("/api/targets").bodyAsText(), "\"registeredId\":\"9007199254740993\"")
        assertContains(client.get("/api/available-sources").bodyAsText(), "\"id\":\"9007199254740993\"")
        assertContains(client.get("/api/available-sources").bodyAsText(), ":example:assembleEnDebug")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/sources/9007199254740993").status)
    }
}
