package ireader.testserver

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.serialization.kotlinx.json.*
import ireader.core.http.HttpClientsInterface
import ireader.core.http.NetworkConfig
import ireader.core.http.SSLConfiguration
import ireader.core.http.CookieSynchronizer
import ireader.core.source.Dependencies
import ireader.core.source.CatalogSource
import ireader.core.source.model.*
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages source instances for testing
 */
class SourceManager : AutoCloseable {
    private val sources = ConcurrentHashMap<Long, CatalogSource>()

    private val httpClient = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                isLenient = true
            })
        }
        engine {
            config {
                followRedirects(true)
                followSslRedirects(true)
            }
        }
    }

    private val preferences = ConcurrentHashMap<String, TestPreferenceStore>()

    fun dependencies(key: String) = Dependencies(
        httpClients = TestHttpClients(httpClient),
        preferences = preferences.computeIfAbsent(key) { TestPreferenceStore() }
    )

    fun registerSource(source: CatalogSource) { sources[source.id] = source }
    fun getSource(id: Long): CatalogSource? = sources[id]
    fun getAllSources(): List<CatalogSource> = sources.values.sortedWith(compareBy({ it.name }, { it.lang }))
    override fun close() = httpClient.close()

    fun getSourceInfo(source: CatalogSource): SourceInfo {
        val filters = source.getFilters().map { filter ->
            FilterInfo(
                name = filter.name,
                type = filter::class.simpleName ?: "Unknown",
                options = when (filter) {
                    is Filter.Sort -> filter.options.toList()
                    is Filter.Select -> filter.options.toList()
                    else -> null
                }
            )
        }

        return SourceInfo(
            id = source.id.toString(),  // Convert to string for JavaScript
            name = source.name,
            lang = source.lang,
            baseUrl = (source as? ireader.core.source.HttpSource)?.baseUrl ?: "",
            hasFilters = filters.isNotEmpty(),
            hasCommands = source.getCommands().isNotEmpty(),
            filters = filters,
            listings = source.getListings().map { it.name }
        )
    }
}

/**
 * Simple HTTP clients implementation for testing - implements the interface directly
 */
class TestHttpClients(private val client: HttpClient) : HttpClientsInterface {
    override val default: HttpClient get() = client
    override val cloudflareClient: HttpClient get() = client
    override val browser: ireader.core.http.BrowserEngine get() = ireader.core.http.BrowserEngine()
    override val config: NetworkConfig get() = NetworkConfig()
    override val sslConfig: SSLConfiguration get() = SSLConfiguration()
    override val cookieSynchronizer: CookieSynchronizer get() = CookieSynchronizer()
}
