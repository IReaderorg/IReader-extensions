package ireader.testserver

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

class TestPreferenceStoreTest {
    @Test
    fun preferencesFollowReloadsAndStayScopedToOneTarget() = runBlocking {
        val store = TestPreferenceStore()
        val sort = store.getInt("sort", 3)
        val state = sort.stateIn(this)
        try {
            assertEquals(3, state.value)
            assertFalse(sort.isSet())
            val other = store.getInt("sort")
            other.set(5)
            withTimeout(2000) { state.first { it == 5 } }
            assertTrue(sort.isSet())
            assertFalse(TestPreferenceStore().getInt("sort").isSet())
            sort.delete()
            withTimeout(2000) { state.first { it == 3 } }
            assertEquals(0, other.get())
        } finally {
            coroutineContext.cancelChildren()
        }
    }

    @Test
    fun roundTripsSerializedAndNullableValues() {
        val store = TestPreferenceStore()
        val obj = store.getObject("format", 0, { "v$it" }, { it.removePrefix("v").toInt() })
        obj.set(7)
        val raw = store.getString("format")
        assertEquals("v7", raw.get())
        raw.set("v10")
        assertEquals(10, obj.get())
        raw.set("bad")
        assertEquals(0, obj.get())
        val nullable = store.getJsonObject("json", "default", String.serializer().nullable)
        nullable.set(null)
        assertTrue(nullable.isSet())
        assertNull(nullable.get())
        nullable.delete()
        assertEquals("default", nullable.get())
        val names = store.getStringSet("languages")
        names.set(setOf("fa", "en,US"))
        assertEquals(setOf("fa", "en,US"), names.get())
    }
}
