package ly.anoma.hex.remote

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

class ClipboardDeliveryTest {
    @Test fun `rapid copies coalesce without queueing old clipboard contents`() {
        val work = mutableListOf<Runnable>()
        val sent = mutableListOf<String>()
        val delivery = ClipboardDelivery(Executor { work.add(it) })
        delivery.submit { sent.add("old") }
        delivery.submit { sent.add("latest") }
        assertEquals(1, work.size)
        work.removeAt(0).run()
        assertEquals(listOf("latest"), sent)
    }
    @Test fun `disable clears pending content and later copies still work`() {
        val work = mutableListOf<Runnable>()
        val sent = mutableListOf<String>()
        val delivery = ClipboardDelivery(Executor { work.add(it) })
        delivery.submit { sent.add("private") }
        delivery.clear()
        work.removeAt(0).run()
        assertTrue(sent.isEmpty())
        delivery.submit { sent.add("new") }
        work.removeAt(0).run()
        assertEquals(listOf("new"), sent)
    }
    @Test fun `copy during an upload sends only newest pending copy even after failure`() {
        val work = mutableListOf<Runnable>()
        val sent = mutableListOf<String>()
        val delivery = ClipboardDelivery(Executor { work.add(it) })
        delivery.submit {
            sent.add("first")
            delivery.submit { sent.add("superseded") }
            delivery.submit { sent.add("last") }
            throw IllegalStateException("offline")
        }
        work.removeAt(0).run()
        assertEquals(listOf("first", "last"), sent)
    }
}
