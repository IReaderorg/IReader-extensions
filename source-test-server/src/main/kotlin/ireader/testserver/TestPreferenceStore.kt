package ireader.testserver

import ireader.core.prefs.Preference
import ireader.core.prefs.PreferenceStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule

/** Shared across reloads of one flavor. Values stay in memory until the tester stops. */
internal class TestPreferenceStore : PreferenceStore {
    private val values = ConcurrentHashMap<String, MutableStateFlow<String?>>()

    override fun getString(key: String, defaultValue: String) =
        getObject(key, defaultValue, { it }, { it })

    override fun getLong(key: String, defaultValue: Long) =
        getObject(key, defaultValue, { it.toString() }, String::toLong)

    override fun getInt(key: String, defaultValue: Int) =
        getObject(key, defaultValue, { it.toString() }, String::toInt)

    override fun getFloat(key: String, defaultValue: Float) =
        getObject(key, defaultValue, { it.toString() }, String::toFloat)

    override fun getBoolean(key: String, defaultValue: Boolean) =
        getObject(key, defaultValue, { it.toString() }, String::toBooleanStrict)

    override fun getStringSet(key: String, defaultValue: Set<String>) =
        getObject(key, defaultValue, { Json.encodeToString(it) }, { Json.decodeFromString(it) })

    override fun <T> getObject(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> {
        val state = values.computeIfAbsent(key) { MutableStateFlow(null) }
        return object : Preference<T> {
            private fun decode(raw: String?): T {
                if (raw == null) return defaultValue
                return try {
                    deserializer(raw)
                } catch (_: Exception) {
                    defaultValue
                }
            }

            override fun key() = key
            override fun get() = decode(state.value)
            override fun set(value: T) { state.value = serializer(value) }
            override fun isSet() = state.value != null
            override fun delete() { state.value = null }
            override fun defaultValue() = defaultValue
            override fun changes() = state.map(::decode).distinctUntilChanged()
            override fun stateIn(scope: CoroutineScope) = changes().stateIn(scope, SharingStarted.Eagerly, get())
        }
    }

    override fun <T> getJsonObject(
        key: String,
        defaultValue: T,
        serializer: KSerializer<T>,
        serializersModule: SerializersModule,
    ): Preference<T> {
        val json = Json { this.serializersModule = serializersModule }
        return getObject(key, defaultValue,
            { json.encodeToString(serializer, it) },
            { json.decodeFromString(serializer, it) },
        )
    }
}
