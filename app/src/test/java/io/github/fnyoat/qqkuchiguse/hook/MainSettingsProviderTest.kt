package io.github.fnyoat.qqkuchiguse.hook

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MainSettingsProviderTest {
    abstract class Provider {
        abstract fun f(context: Context): List<*>
        fun cached(): List<*> = emptyList<Any>()
    }

    class MainProvider : Provider() {
        override fun f(context: Context): List<*> = emptyList<Any>()
        fun unrelated(context: Context): List<*> = listOf(context)
    }

    class SettingsFragment(val provider: MainProvider)
    class OlderFragment(val provider: Provider)

    @Test
    fun findsOnlyTheConcreteMainSettingsBuilder() {
        val expected = MainProvider::class.java.getDeclaredMethod("f", Context::class.java)
        assertEquals(
            listOf(expected),
            QqSettingsInjector.mainSettingsBuilders(SettingsFragment::class.java, Provider::class.java),
        )
    }

    @Test
    fun abstractProviderFieldLeavesOlderHostDiscoveryAvailable() {
        assertTrue(QqSettingsInjector.mainSettingsBuilders(OlderFragment::class.java, Provider::class.java).isEmpty())
    }
}
