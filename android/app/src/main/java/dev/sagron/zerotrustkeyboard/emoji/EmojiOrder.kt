// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

/**
 * The order of the emoji an emoji search finds. The emoji word list ranks the emoji of
 * every search word, best first ("heart" finds the red heart first), but the dictionary
 * engine gives all emoji of one word the same score and returns them in no useful order.
 * Plain Kotlin, so it is tested without a phone.
 */
object EmojiOrder {
    /**
     * [found] in the order to show: first the emoji the word list ranks for the words that
     * were typed, the highest [weights] first, then the rest (found through the start of
     * a longer word) as they came.
     * @param weights the list's weight of an emoji for the typed words, higher is better
     */
    fun <T> sorted(found: List<T>, weights: Map<String, Int>, emojiOf: (T) -> String): List<T> {
        if (weights.isEmpty()) return found
        return found.withIndex()
            .sortedWith(compareByDescending<IndexedValue<T>> { weights[emojiOf(it.value)] ?: -1 }.thenBy { it.index })
            .map { it.value }
    }

    /** Adds one typed word's emoji with their weights to [weights]. */
    fun add(weights: MutableMap<String, Int>, emojiWithWeight: List<Pair<String, Int>>) {
        for ((emoji, weight) in emojiWithWeight) weights[emoji] = (weights[emoji] ?: 0) + weight
    }
}
