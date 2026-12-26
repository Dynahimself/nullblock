package dev.dyna.nullblock.words

import org.junit.Assert.*
import org.junit.Test

class WordDictionaryTest {
    private val all = WordDictionary.all

    @Test fun sixFullCategoriesWithoutASharedWord() {
        assertEquals(listOf("SYSTEMS", "COSMOS", "NATURE", "PHILOSOPHY", "ARCANA", "EVERYDAY", "MIXED"), WordCategory.entries.map { it.name })
        assertEquals(WordCategory.entries - WordCategory.MIXED, WordCategory.themes)
        assertTrue("${all.size} words", all.size >= 500)
        assertEquals(all.size, all.map { it.text }.toSet().size)
        for (theme in WordCategory.themes) {
            val words = WordDictionary.words(theme)
            val tiers = WordTier.entries.map { tier -> words.count { it.tier == tier } }
            println("WORDS $theme ${words.size}: short, medium, long $tiers, lengths ${words.groupingBy { it.text.length }.eachCount().toSortedMap()}")
            assertTrue("$theme has ${words.size}", words.size >= 100)
            assertTrue(words.all { it.category == theme })
            // Ten waves of ZEN without a repeated long word, and enough of the shorter ones.
            assertTrue("$theme $tiers", tiers.min() >= 30)
            // BLITZ plays on nine cells.
            assertTrue(words.count { it.tier == WordTier.LONG && it.text.length <= WordMode.BLITZ.size } >= 20)
            assertEquals((4..10).toSet(), words.map { it.text.length }.toSet())
        }
        assertEquals(all, WordDictionary.words(WordCategory.MIXED))
        assertEquals(all, WordCategory.themes.flatMap(WordDictionary::words))
        assertEquals(all.indices.toList(), all.map { it.index })
        println("WORDS ${all.size} in total, ${all.sumOf { it.text.length + it.clue.length + 2 }} bytes raw")
        assertTrue(all.sumOf { it.text.length + it.clue.length + 2 } < 30_000)
    }

    @Test fun everyWordIsPlainAndReadsOneWayOnly() {
        for (word in all) {
            assertTrue(word.text, Regex("[A-Z]{4,10}").matches(word.text))
            // A palindrome has no direction to learn from.
            assertNotEquals(word.text, word.text.reversed())
            assertTrue("${word.text} has no vowel", word.text.any { it in "AEIOUY" })
        }
        val texts = all.map { it.text }.toSet()
        assertEquals(emptyList<String>(), texts.filter { it.reversed() in texts })
    }

    @Test fun everyClueIsShortFactualAndKeepsItsSecret() {
        for (word in all) {
            val clue = word.clue
            assertTrue("${word.text}: $clue", clue.split(' ').size in 3..6 && clue.length <= 40)
            assertTrue("${word.text}: $clue", Regex("[A-Z][A-Za-z0-9 ,.+']*[A-Za-z0-9+]").matches(clue))
            for (token in Regex("[A-Z]+").findAll(clue.uppercase()).map { it.value }) {
                assertFalse("${word.text}: $clue", word.text in token)
                val stem = token.commonPrefixWith(word.text).length
                assertTrue("${word.text} shares a stem with its clue: $clue", stem < 4)
            }
        }
        assertEquals("no two words share a clue", all.size, all.map { it.clue.lowercase() }.toSet().size)
    }

    @Test fun nothingCrudeOnTheList() {
        val blocked = WordBank.BLOCKED.split(' ')
        assertTrue(blocked.all { Regex("[A-Z]{3,}").matches(it) })
        for (word in all) for (bad in blocked) {
            assertFalse("$bad in ${word.text}", bad in word.text || bad in word.text.reversed())
            assertFalse("$bad in ${word.clue}", Regex("\\b$bad").containsMatchIn(word.clue.uppercase()))
        }
    }

    @Test fun clashesFindHiddenReversedAndNamedWords() {
        fun word(text: String, clue: String = "Nothing to see here") = WordEntry(0, text, WordCategory.SYSTEMS, clue)
        assertTrue(word("SYNTAX").clashes(word("TAXI").let { word("NTAX") }))
        assertTrue(word("STAR").clashes(word("STARFISH")))
        assertTrue(word("STARFISH").clashes(word("STAR")))
        assertTrue("backwards", word("RATS").clashes(word("STARFISH")))
        assertTrue("backwards", word("STARFISH").clashes(word("SIFR")))
        assertTrue("named in the clue", word("RIGEL", "Blue supergiant at Orion's foot").clashes(word("ORION")))
        assertTrue(word("ORION").clashes(word("RIGEL", "Blue supergiant at Orion's foot")))
        assertTrue(word("STAR").clashes(word("STAR")))
        assertFalse(word("KERNEL").clashes(word("LINKER")))
        assertFalse("an overlap is not a hiding place", word("CRATER").clashes(word("TERNARY")))
    }
}
