package ireader.testserver

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerTest {
    @Test
    fun statusResponsesAreJson() = testApplication {
        application {
            configurePlugins()
            configureRouting()
        }
        val response = client.get("/api/dex2jar-status")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertTrue(response.contentType()?.match(ContentType.Application.Json) == true)
    }

    @Test
    fun postFromOtherOriginIsDenied() = testApplication {
        application {
            configurePlugins()
            configureRouting()
        }
        val response = client.post("/api/logs/clear") { header(HttpHeaders.Origin, "https://unrelated.example") }
        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun invalidLimitDoesNotCrashLogEndpoint() = testApplication {
        application {
            configurePlugins()
            configureRouting()
        }
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/logs?limit=-1").status)
    }

    @Test
    fun onlyRegisteredTargetsAreAccepted() = testApplication {
        application {
            configurePlugins()
            configureRouting()
        }
        val response = client.post("/api/build/unknown?target=invalid")
        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("[]", client.get("/api/builds").bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.get("/api/builds/missing").status)
        assertEquals(HttpStatusCode.Conflict, client.post("/api/builds/missing/cancel").status)
    }

    @Test
    fun duplicateDisplayNamesRequireAnUnambiguousTarget() {
        val targets = listOf("ru", "en").map { BuildTarget("$it/shared/$it", "Shared", it, "main", "2.1") }
        ServerWorkspace(targets = targets).use { workspace ->
            assertEquals(null, workspace.find(null, "Shared", null))
            assertEquals(targets.first(), workspace.find(null, "shared", "ru"))
            assertEquals(targets.last(), workspace.find("en/shared/en", null, null))
            assertEquals(null, workspace.find("missing", "Shared", "en"))
        }
    }

    @Test
    fun sameOriginLogRequestReturnsJson() = testApplication {
        application {
            configurePlugins()
            configureRouting()
        }
        val response = client.post("/api/logs/clear") { header(HttpHeaders.Origin, "http://localhost") }
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.bodyAsText().contains("Logs cleared"))
    }
}
