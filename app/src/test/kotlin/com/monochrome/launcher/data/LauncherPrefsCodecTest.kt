package com.monochrome.launcher.data

import com.monochrome.launcher.model.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherPrefsCodecTest {

    @Test
    fun orderedListRoundTripDeduplicatesAndPreservesOrder() {
        val input = listOf(
            "com.google.android.dialer/.DialerActivity",
            "com.google.android.apps.messaging/.MainActivity",
            "com.google.android.dialer/.DialerActivity",
            "",
            "com.android.chrome/.Main"
        )
        val encoded = LauncherPrefs.encodeOrderedList(input)
        val decoded = LauncherPrefs.parseOrderedList(encoded)

        assertEquals(
            listOf(
                "com.google.android.dialer/.DialerActivity",
                "com.google.android.apps.messaging/.MainActivity",
                "com.android.chrome/.Main"
            ),
            decoded
        )
    }

    @Test
    fun emptyOrNullListDecodesEmpty() {
        assertEquals(emptyList<String>(), LauncherPrefs.parseOrderedList(null))
        assertEquals(emptyList<String>(), LauncherPrefs.parseOrderedList("   "))
    }

    @Test
    fun componentKeyFormatIsStable() {
        assertEquals(
            "com.example.app/com.example.app.MainActivity",
            AppEntry.buildComponentKey("com.example.app", "com.example.app.MainActivity")
        )
    }
}
