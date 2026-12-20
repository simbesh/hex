package ly.anoma.hex.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardGridTest {
    private fun image(index: Int) = ClipboardEntry(StoredClipboardImage("image$index", "image/png", 1), index.toLong())
    private val phone = ClipboardGrid.columns(384)

    @Test fun phoneFitsFourImagesOrTwoTextsAcross() {
        val images = List(9, ::image)
        val texts = List(5) { ClipboardEntry("clip $it", it.toLong()) }
        assertEquals(images.chunked(4), ClipboardGrid.rows(images, phone))
        assertEquals(texts.chunked(2), ClipboardGrid.rows(texts, phone))
    }

    @Test fun mixedRowsPreservePinsAndRecencyEvenWhenTheNextClipCannotFit() {
        val pinned = ClipboardEntry("keep", 1L, pinned = true)
        val text = ClipboardEntry("new", 4L)
        val items = listOf(pinned, image(5), text, image(3), image(2))
        assertEquals(listOf(items.take(2), items.drop(2)), ClipboardGrid.rows(items, phone))
    }

    @Test fun narrowAndWideKeyboardsKeepWholeTextTiles() {
        val items = List(7) { ClipboardEntry("clip $it", it.toLong()) }
        assertEquals(items.chunked(1), ClipboardGrid.rows(items, ClipboardGrid.columns(280)))
        assertEquals(items.chunked(5), ClipboardGrid.rows(items, ClipboardGrid.columns(800)))
        assertEquals(emptyList<List<ClipboardEntry>>(), ClipboardGrid.rows(emptyList(), phone))
    }
}
