package ly.anoma.hex.keyboard

import android.content.ClipDescription
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labs › Keyboard › Clipboard history (ClipboardHistory.kt): what is never kept, how long the rest stays, pins, the
 * limits, Clear, and that off means no listener, no read and nothing kept. */
class ClipboardHistoryTest {
    private fun keeps(text: String? = "a copy", isText: Boolean = true, sensitive: Boolean = false, own: Boolean = false,
                      secureField: Boolean = false, noLearning: Boolean = false) =
        ClipboardRules.keeps(text, isText, sensitive, own, secureField, noLearning)
    /** A description's extras as the store reads them: one boolean per key. */
    private fun extras(vararg set: String): (String) -> Boolean = { it in set }

    @Test fun aPlainCopyIsKept() = assertTrue(keeps())

    // What is never kept, one case each.

    @Test fun aClipMarkedSensitiveWithAndroid13sConstantIsNotKept() {
        // ClipDescription.EXTRA_IS_SENSITIVE (Android 13 and later) is the key the store reads.
        assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, ClipboardRules.SENSITIVE)
        assertTrue(ClipboardRules.sensitive(extras(ClipDescription.EXTRA_IS_SENSITIVE)))
        assertFalse(keeps(sensitive = true))
    }

    @Test fun aClipMarkedSensitiveWithTheLiteralKeyOlderPasswordManagersSetIsNotKept() {
        // Below Android 13 password managers put the key as a string (KeePassDX; Bitwarden does both).
        assertTrue(ClipboardRules.sensitive(extras("android.content.extra.IS_SENSITIVE")))
        assertFalse(ClipboardRules.sensitive(extras()))
        assertFalse(ClipboardRules.sensitive(extras(ClipboardRules.OWN)))
    }

    @Test fun aCopyMadeWhileAPasswordFieldIsOpenIsNotKept() = assertFalse(keeps(secureField = true))

    @Test fun aCopyMadeInAFieldThatAsksNotToBeLearnedFromIsNotKept() = assertFalse(keeps(noLearning = true))

    @Test fun aClipThatIsNotTextIsNotKept() = assertFalse(keeps(isText = false))

    @Test fun aClipWithNoTextIsNotKept() = assertFalse(keeps(text = null))

    @Test fun blankTextIsNotKept() {
        assertFalse(keeps(text = ""))
        assertFalse(keeps(text = " \n\t"))
    }

    @Test fun textOverTheLengthLimitIsNotKept() {
        assertFalse(keeps(text = "x".repeat(ClipboardRules.MAX_LENGTH + 1)))
        assertTrue(keeps(text = "x".repeat(ClipboardRules.MAX_LENGTH)))
    }

    @Test fun hexsOwnCopiesAreNotKept() {
        assertTrue(ClipboardRules.own(extras(ClipboardRules.OWN)))
        assertFalse(ClipboardRules.own(extras(ClipboardRules.SENSITIVE)))
        assertFalse(keeps(own = true))
    }

    // The lab off.

    @Test fun withTheLabOffTheClipboardIsNeverListenedToOrRead() {
        var listens = 0; var reads = 0; var forgets = 0
        val keeper = ClipboardKeeper(enabled = { false }, listen = { listens++ }, read = { reads++ }, forget = { forgets++ })
        keeper.sync(); keeper.copied(); keeper.copied(); keeper.stop()
        assertEquals(listOf(0, 0, 0), listOf(listens, reads, forgets))
        assertFalse(keeper.listening)
    }

    @Test fun turningItOffRemovesTheListenerAndDeletesEverything() {
        var on = true
        val calls = mutableListOf<String>()
        val keeper = ClipboardKeeper(enabled = { on }, listen = { calls += if (it) "add" else "remove" },
            read = { calls += "read" }, forget = { calls += "forget" })
        keeper.sync(); keeper.sync(); keeper.copied()
        on = false
        keeper.copied() // a copy announced as the lab turns off is not read
        keeper.sync(); keeper.copied()
        assertEquals(listOf("add", "read", "remove", "forget"), calls)
        assertFalse(keeper.listening)
    }

    @Test fun theKeyboardGoingAwayRemovesTheListenerButKeepsTheTexts() {
        val calls = mutableListOf<String>()
        val keeper = ClipboardKeeper(enabled = { true }, listen = { calls += if (it) "add" else "remove" },
            read = { calls += "read" }, forget = { calls += "forget" })
        keeper.sync(); keeper.stop(); keeper.copied()
        assertEquals(listOf("add", "remove"), calls)
    }

    // How long texts stay, pins, limits and Clear.

    @Test fun oldAndFutureCopiesStayWithoutExpiry() {
        val items = listOf(ClipboardEntry("old", 0), ClipboardEntry("future", Long.MAX_VALUE))
        assertEquals(listOf("future", "old"), ClipboardRules.current(items).map { it.text })
    }

    @Test fun pastingMovesToTheTopOfItsGroupAndPreservesTheCopyTime() {
        val items = listOf(ClipboardEntry("pin", 1, true), ClipboardEntry("new", 20), ClipboardEntry("old", 10))
        val pasted = ClipboardRules.pasted(items, ClipboardContent.Text("old"), 30)
        assertEquals(listOf("pin", "old", "new"), pasted.map { it.text })
        assertEquals(10L, pasted[1].copiedAt)
        assertEquals(30L, pasted[1].usedAt)
        assertEquals(listOf("old", "new"), ClipboardRules.current(pasted.filterNot { it.pinned }).map { it.text })
    }

    @Test fun pastingAPinMovesItAboveOtherPinsEvenAfterAClockChange() {
        val items = listOf(ClipboardEntry("new pin", 20, true), ClipboardEntry("old pin", 10, true), ClipboardEntry("recent", 30))
        assertEquals(listOf("old pin", "new pin", "recent"), ClipboardRules.pasted(items, ClipboardContent.Text("old pin"), 5).map { it.text })
    }

    @Test fun pastingDoesNotRecreateADeletedCopyOrChangeItsCopyTime() {
        val items = listOf(ClipboardEntry("old", 10))
        assertEquals(items, ClipboardRules.pasted(items, ClipboardContent.Text("deleted"), 30))
        val pasted = ClipboardRules.pasted(items, ClipboardContent.Text("old"), 86_400_100).single()
        assertEquals(10L, pasted.copiedAt)
    }

    @Test fun theLatestCopyCanBePreviewedRegardlessOfAgePinsOrPasteRecency() {
        val older = ClipboardEntry("older item", 1, pinned = true, usedAt = 86_400_000)
        val latest = ClipboardEntry(StoredClipboardImage("image", "image/png", 10L), 5)
        assertEquals(latest, ClipboardRules.latestCopy(listOf(older, latest)))
        assertEquals(null, ClipboardRules.latestCopy(emptyList()))
    }

    @Test fun pinningAndUnpinningMoveATextBetweenTheTwoGroups() {
        val items = listOf(ClipboardEntry("b", 20), ClipboardEntry("a", 10))
        val pinned = ClipboardRules.pin(items, ClipboardContent.Text("a"), true)
        assertEquals(listOf(ClipboardEntry("a", 10, pinned = true), ClipboardEntry("b", 20)), pinned)
        assertEquals(listOf(ClipboardEntry("b", 20), ClipboardEntry("a", 10)), ClipboardRules.pin(pinned, ClipboardContent.Text("a"), false))
    }

    @Test fun aRepeatedCopyMovesToTheTopAndKeepsItsPin() {
        val start = listOf(ClipboardEntry("b", 20), ClipboardEntry("a", 10, pinned = true))
        assertEquals(listOf(ClipboardEntry("a", 30, pinned = true), ClipboardEntry("b", 20)), ClipboardRules.add(start, ClipboardContent.Text("a"), 30))
        assertEquals(listOf("c", "b"), ClipboardRules.add(listOf(ClipboardEntry("b", 20)), ClipboardContent.Text("c"), 30).map { it.text })
    }

    @Test fun twentyRecentAndTwentyPinnedAreKeptPinnedFirst() {
        val recent = (1..25).map { ClipboardEntry("r$it", it.toLong()) }
        val pinned = (1..25).map { ClipboardEntry("p$it", it.toLong(), pinned = true) }
        val kept = ClipboardRules.current(recent + pinned)
        assertEquals((25 downTo 6).map { "p$it" } + (25 downTo 6).map { "r$it" }, kept.map { it.text })
    }

    @Test fun theTwentyFirstCopyPushesOutTheOldest() {
        val items = (1..20).fold(emptyList<ClipboardEntry>()) { list, i -> ClipboardRules.add(list, ClipboardContent.Text("t$i"), i.toLong()) }
        val after = ClipboardRules.add(items, ClipboardContent.Text("t21"), 21)
        assertEquals(20, after.size)
        assertFalse(after.any { it.text == "t1" })
        assertEquals("t21", after.first().text)
    }

    @Test fun configurableLimitKeepsMostRecentlyUsedAndPreservesPinsWhenReduced() {
        val copies = (1..100).map { ClipboardEntry("t$it", it.toLong()) } + ClipboardEntry("pin", 0, true)
        assertEquals(101, ClipboardRules.current(copies, 100).size)
        assertEquals(51, ClipboardRules.current(copies, 50).size)
        val pasted = ClipboardRules.pasted(copies, ClipboardContent.Text("t1"), 101, 100)
        val reduced = ClipboardRules.current(pasted, 20)
        assertEquals(21, reduced.size)
        assertEquals(listOf("pin", "t1", "t100"), reduced.take(3).map { it.text })
        assertFalse(reduced.any { it.text == "t81" })
    }

    @Test fun deleteRemovesOneTextPinnedOrNot() {
        val items = listOf(ClipboardEntry("a", 2, pinned = true), ClipboardEntry("b", 1))
        assertEquals(listOf("b"), ClipboardRules.delete(items, ClipboardContent.Text("a")).map { it.text })
        assertEquals(listOf("a"), ClipboardRules.delete(items, ClipboardContent.Text("b")).map { it.text })
    }

    @Test fun clearLeavesThePinnedTexts() {
        val items = listOf(ClipboardEntry("p", 1, pinned = true), ClipboardEntry("a", 3), ClipboardEntry("b", 2))
        assertEquals(listOf(ClipboardEntry("p", 1, pinned = true)), ClipboardRules.clear(items))
    }

    @Test fun imagesAndTextShareTheHistorySizeAndPreservePins() {
        val image = StoredClipboardImage("image", "image/png", 10L)
        var items = ClipboardRules.add(emptyList(), image, 10, limit = 1)
        items = ClipboardRules.pin(items, image, true, limit = 1)
        items = ClipboardRules.add(items, ClipboardContent.Text("new"), 30, limit = 1)
        items = ClipboardRules.add(items, image, 40, limit = 1)
        assertEquals(listOf(ClipboardEntry(image, 40, pinned = true), ClipboardEntry("new", 30)), items)
        assertEquals(listOf(ClipboardEntry("new", 30)), ClipboardRules.delete(items, image))
    }

    @Test fun anImageThatFinishesSavingLateDoesNotJumpAheadOfNewerText() {
        val image = StoredClipboardImage("image", "image/png", 10L)
        val items = ClipboardRules.add(listOf(ClipboardEntry("new", 30)), image, 10)
        assertEquals(listOf(ClipboardEntry("new", 30), ClipboardEntry(image, 10)), items)
    }

    @Test fun imageBudgetKeepsPinsAndDoesNotDisplaceText() {
        val images = (1..8).map { index ->
            ClipboardEntry(StoredClipboardImage("$index", "image/png", ClipboardImageFiles.MAX_IMAGE_BYTES),
                index.toLong(), pinned = index == 1)
        }
        val text = ClipboardEntry("text", 2L)
        val kept = ClipboardRules.current(images + text)
        assertEquals(listOf(images.first()) + images.takeLast(5).reversed() + text, kept)
    }

    @Test fun deleteAllIsOfferedOnlyWithItsLabOnAndATextPinned() {
        val pinned = ClipboardEntry("p", 1, pinned = true)
        assertTrue(ClipboardRules.canDeleteAll(true, listOf(pinned)))
        assertTrue(ClipboardRules.canDeleteAll(true, listOf(pinned, ClipboardEntry("a", 3))))
        assertFalse(ClipboardRules.canDeleteAll(true, listOf(ClipboardEntry("a", 3))))
        assertFalse(ClipboardRules.canDeleteAll(false, listOf(pinned)))
    }

    @Test fun deletingAllTextsPreservesImagesAndTheirPins() {
        val image = ClipboardEntry(StoredClipboardImage("image", "image/png", 300L), 1, pinned = true)
        val recent = image.copy(content = StoredClipboardImage("recent", "image/png", 200L), pinned = false)
        val text = ClipboardEntry("message", 2)
        assertFalse(ClipboardRules.canDeleteAll(true, listOf(image, text)))
        assertEquals(listOf(image, recent), ClipboardRules.clearTexts(listOf(image, text.copy(pinned = true), recent, text)))
    }

    @Test fun thePanelShowsATextsOwnLinesWithoutBlankOnes() {
        assertEquals("first\nsecond\nthird", ClipboardRules.preview("  first\n\n\n  second\nthird \n"))
    }

    @Test fun persistenceRunsOffTheCallerThreadCoalescesBurstsAndHonorsDelete() {
        val dir = Files.createTempDirectory("hex-clipboard-persist").toFile()
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-clipboard-writer").apply { isDaemon = true } }
        try {
            val target = File(dir, "clipboard-history.json")
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val settled = CountDownLatch(2)
            val writerThread = AtomicReference<Thread>()
            val events = Collections.synchronizedList(ArrayList<String>())

            val persistence = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    writerThread.set(Thread.currentThread())
                    if (snapshot == "v1") {
                        firstStarted.countDown()
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText(snapshot)
                    events.add("write:$snapshot")
                    settled.countDown()
                },
                remove = { file ->
                    file.delete()
                    events.add("delete")
                },
            )

            // v1 starts on the background thread; caller returns immediately without blocking on fsync.
            persistence.save(target, "v1")
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
            assertNotEquals(Thread.currentThread(), writerThread.get())

            // Rapid intermediate snapshots v2..v19 coalesce into v20 while v1 is in flight.
            for (i in 2..20) persistence.save(target, "v$i")
            releaseFirst.countDown()
            assertTrue(settled.await(5, TimeUnit.SECONDS))
            executor.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(listOf("write:v1", "write:v20"), events.toList())
            assertEquals("v20", target.readText())

            // A delete queued after a write removes the file and never lets an earlier queued write win.
            val blockWrite = CountDownLatch(1)
            val writeEntered = CountDownLatch(1)
            val log = Collections.synchronizedList(ArrayList<String>())
            val deleting = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    if (snapshot == "hold") {
                        writeEntered.countDown()
                        assertTrue(blockWrite.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText(snapshot)
                    log.add("write:$snapshot")
                },
                remove = { file ->
                    file.delete()
                    log.add("delete")
                },
            )

            deleting.save(target, "hold")
            assertTrue(writeEntered.await(5, TimeUnit.SECONDS))
            deleting.save(target, "superseded")
            deleting.delete(target)
            blockWrite.countDown()
            executor.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(listOf("write:hold", "delete"), log.toList())
            assertFalse(target.exists())
        } finally {
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }
}
