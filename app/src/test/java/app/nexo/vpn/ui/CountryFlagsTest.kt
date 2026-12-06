package app.nexo.vpn.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CountryFlagsTest {
    private val de = "🇩🇪"

    @Test
    fun emojiAnywhereInName() {
        assertEquals(de to "Germany", splitFlag("🇩🇪 Germany"))
        assertEquals(de to "[VLESS] Frankfurt", splitFlag("[VLESS] 🇩🇪 Frankfurt"))
        assertEquals(de to "Germany", splitFlag("Germany 🇩🇪"))
        assertEquals(de to "1 | Germany", splitFlag("1 | 🇩🇪 | Germany"))
        assertEquals(de to "Germany", splitFlag("[🇩🇪] Germany"))
        assertEquals(de to "Germany", splitFlag("﻿​🇩🇪 Germany"))
        assertEquals(de to "🇩🇪", splitFlag("🇩🇪"))
    }

    @Test
    fun countryFromWords() {
        assertEquals(de to "Германия 1", splitFlag("Германия 1"))
        assertEquals(de to "Сервер в Германии", splitFlag("Сервер в Германии"))
        assertEquals("🇳🇱" to "NL-2 Fast", splitFlag("NL-2 Fast"))
        assertEquals("🇳🇱" to "Amsterdam #3", splitFlag("Amsterdam #3"))
        assertEquals("🇺🇸" to "United States | Reality", splitFlag("United States | Reality"))
        assertEquals("🇬🇧" to "UK London", splitFlag("UK London"))
        assertEquals("🇺🇸" to "Нью-Йорк", splitFlag("Нью-Йорк"))
        assertEquals("🇦🇹" to "Австрия", splitFlag("Австрия"))
        assertEquals("🇦🇺" to "Австралия", splitFlag("Австралия"))
    }

    @Test
    fun noFalsePositives() {
        assertNull(splitFlag("Plain name").first)
        assertNull(splitFlag("Fast server 1").first)
        assertNull(splitFlag("1.2.3.4:443").first)
        assertNull(splitFlag("Быстрый сервер").first)
        assertNull(splitFlag("Vless reality in").first) // «in» строчными — не код страны
    }

    @Test
    fun flagOfIso() {
        assertEquals(de, CountryFlags.flagOf("de"))
    }
}
