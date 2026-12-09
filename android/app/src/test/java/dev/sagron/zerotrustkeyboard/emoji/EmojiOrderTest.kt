// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiOrderTest {
    @Test fun `the emoji of the typed word come in the list's order`() {
        val weights = HashMap<String, Int>()
        EmojiOrder.add(weights, listOf("❤️" to 14, "💔" to 13, "💕" to 12))
        // The engine returned them in another order, with one found through a longer word.
        val found = listOf("💕", "🎧", "💔", "❤️")
        assertEquals(listOf("❤️", "💔", "💕", "🎧"), EmojiOrder.sorted(found, weights) { it })
    }

    @Test fun `emoji the list does not rank keep the order they came in`() {
        val weights = hashMapOf("⭐" to 3)
        assertEquals(listOf("⭐", "b", "a", "c"), EmojiOrder.sorted(listOf("b", "a", "⭐", "c"), weights) { it })
        assertEquals(listOf("b", "a"), EmojiOrder.sorted(listOf("b", "a"), emptyMap()) { it })
    }

    @Test fun `an emoji that fits two typed words comes before one that fits one`() {
        val weights = HashMap<String, Int>()
        EmojiOrder.add(weights, listOf("❤️" to 14, "🔴" to 10))      // "red"
        EmojiOrder.add(weights, listOf("💙" to 14, "❤️" to 13))      // "heart"
        assertEquals(listOf("❤️", "💙", "🔴"), EmojiOrder.sorted(listOf("🔴", "💙", "❤️"), weights) { it })
    }

    @Test fun `equal weights keep the order they came in`() {
        val weights = hashMapOf("a" to 1, "b" to 1, "c" to 1)
        assertEquals(listOf("c", "a", "b"), EmojiOrder.sorted(listOf("c", "a", "b"), weights) { it })
    }
}
