package ireader.test

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import ireader.core.http.HttpClientsInterface
import ireader.core.prefs.PreferenceStore
import ireader.core.source.Dependencies
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking

/**
 * Run the real extension with an in-memory HTTP transport. Fail on unexpected
 * dependencies instead of silently reaching a website or a device.
 */
fun <T> withSource(
    create: (Dependencies) -> T,
    respond: MockRequestHandler,
    check: suspend (T) -> Unit,
) {
    val client = HttpClient(MockEngine) {
        engine { addHandler(respond) }
        followRedirects = false
    }
    client.use {
        val source = create(testDependencies(client))
        runBlocking { check(source) }
    }
}

internal fun testDependencies(client: HttpClient): Dependencies {
    val http = object : HttpClientsInterface {
        override val default = client
        override val cloudflareClient = client
        // Several sources catch ordinary request exceptions and switch transports.
        // A fixture violation must reach the test even inside such a fallback.
        override val browser get() = throw AssertionError("Unexpected WebView access")
        override val config get() = error("Unexpected network configuration access")
        override val sslConfig get() = error("Unexpected TLS configuration access")
        override val cookieSynchronizer get() = error("Unexpected cookie access")
    }
    val prefs = Proxy.newProxyInstance(
        PreferenceStore::class.java.classLoader, arrayOf(PreferenceStore::class.java)
    ) { _, method, _ -> error("Unexpected preference access: ${method.name}") } as PreferenceStore
    return Dependencies(http, prefs)
}
