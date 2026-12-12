// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.emoji

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CustomEmojiStoreTest {
    @Test fun `a small picture keeps its size`() {
        assertEquals(120 to 80, CustomEmojiStore.targetSize(120, 80))
        assertEquals(512 to 512, CustomEmojiStore.targetSize(512, 512))
    }

    @Test fun `a large picture shrinks to 512 on its longest side and keeps its shape`() {
        assertEquals(512 to 384, CustomEmojiStore.targetSize(4000, 3000))
        assertEquals(384 to 512, CustomEmojiStore.targetSize(3000, 4000))
        assertEquals(512 to 512, CustomEmojiStore.targetSize(2048, 2048))
    }

    @Test fun `a very thin picture never gets a side of zero`() {
        assertEquals(512 to 1, CustomEmojiStore.targetSize(10_000, 3))
        assertEquals(0 to 0, CustomEmojiStore.targetSize(0, 50))
    }

    @Test fun `a huge photo is read at a fraction of its size but never below the stored size`() {
        assertEquals(1, CustomEmojiStore.sampleSize(512, 512))
        assertEquals(1, CustomEmojiStore.sampleSize(1000, 700))
        assertEquals(2, CustomEmojiStore.sampleSize(1024, 768))
        assertEquals(4, CustomEmojiStore.sampleSize(4000, 3000))
        for ((w, h) in listOf(4000 to 3000, 8192 to 100, 513 to 513, 12_000 to 9000)) {
            val sample = CustomEmojiStore.sampleSize(w, h)
            assertTrue("$w x $h", maxOf(w, h) / sample >= CustomEmojiStore.MAX_SIDE)
        }
    }

    @Test fun `emoji are listed in the order they were added and other files are left out`() {
        val names = listOf(
            CustomEmojiStore.fileName(2_000, 1, "png"),
            CustomEmojiStore.fileName(2_000, 0, "gif"),
            CustomEmojiStore.fileName(999, 0, "png"),
            "adding.tmp",
            "notes.txt",
        )
        val listed = CustomEmojiStore.sorted(names.map { File(it) }.toTypedArray()).map { it.name }
        assertEquals(listOf("0000000000999-000.png", "0000000002000-000.gif", "0000000002000-001.png"), listed)
        assertTrue(CustomEmojiStore.sorted(null).isEmpty())
    }

    @Test fun `only pictures the keyboard stores have a type`() {
        assertEquals("image/png", CustomEmojiStore.mimeOf("a.png"))
        assertEquals("image/gif", CustomEmojiStore.mimeOf("a.GIF"))
        assertNull(CustomEmojiStore.mimeOf("adding.tmp"))
        assertNull(CustomEmojiStore.mimeOf("png"))
    }

    @Test fun `the grid shows at least four emoji side by side`() {
        assertEquals(4, CustomEmojiAdapter.columns(200, 1f))
        assertEquals(6, CustomEmojiAdapter.columns(1080, 2.75f))
        assertEquals(16, CustomEmojiAdapter.columns(2816, 2.75f))
    }

    @Test fun `every orientation note of a photo is undone, the mirrored ones too`() {
        assertEquals(0 to false, CustomEmojiStore.uprightTurn(1))
        assertEquals(0 to true, CustomEmojiStore.uprightTurn(2))
        assertEquals(180 to false, CustomEmojiStore.uprightTurn(3))
        assertEquals(180 to true, CustomEmojiStore.uprightTurn(4))
        assertEquals(270 to true, CustomEmojiStore.uprightTurn(5))
        assertEquals(90 to false, CustomEmojiStore.uprightTurn(6))
        assertEquals(90 to true, CustomEmojiStore.uprightTurn(7))
        assertEquals(270 to false, CustomEmojiStore.uprightTurn(8))
        assertEquals(0 to false, CustomEmojiStore.uprightTurn(0))
    }
}
