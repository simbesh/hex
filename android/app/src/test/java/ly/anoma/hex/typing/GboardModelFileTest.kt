package ly.anoma.hex.typing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class GboardModelFileTest {
    @Test fun invalidImportsPreserveExistingFilesAndRemoveStaging() {
        val directory = Files.createTempDirectory("hex-model-test").toFile()
        try {
            val model = directory.resolve("import").apply { mkdir() }
            model.resolve("previous").writeText("keep")
            val zip = ByteArrayOutputStream().also { bytes -> ZipOutputStream(bytes).use {
                it.putNextEntry(ZipEntry("res/iZX.dict")); it.write(byteArrayOf(1, 2, 3)); it.closeEntry()
            } }.toByteArray()
            for (bytes in listOf(byteArrayOf(), byteArrayOf(1, 2, 3), zip)) {
                assertThrows(Exception::class.java) { GboardModelFile.install(ByteArrayInputStream(bytes), model) }
                assertEquals("keep", model.resolve("previous").readText())
                assertEquals(listOf("import"), directory.list()!!.toList())
            }
            assertFalse(GboardModelFile.verified(model))
        } finally { directory.deleteRecursively() }
    }

    @Test fun protobufRejectsTruncationAndOversizedFields() {
        for (bytes in listOf(byteArrayOf(10, 127), byteArrayOf(8, -128), byteArrayOf(0)))
            assertThrows(IllegalArgumentException::class.java) { GboardWire.read(bytes) }
    }
    @Test fun protobufPreservesContextAndRepeatedCandidates() {
        val bytes = GboardWire.encode {
            text(1, "thank you so ")
            message(3) { text(2, "much") }; message(3) { text(2, "very") }
        }
        val message = GboardWire.read(bytes)
        assertEquals("thank you so ", message.text(1))
        assertEquals(listOf("much", "very"), message.messages(3).map { it.text(2) })
    }
}
