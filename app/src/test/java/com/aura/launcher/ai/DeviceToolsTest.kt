package com.aura.launcher.ai

import com.aura.launcher.assist.Attachments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeviceToolsTest {

    @Test fun timesAreReadInThePhonesZone() {
        val local = LocalDateTime.of(2026, 12, 21, 18, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(local, DeviceTools.parseWhen("2026-12-21T18:00"))
        assertEquals(local, DeviceTools.parseWhen("2026-12-21 18:00"))
        assertEquals(java.time.Instant.parse("2026-12-21T21:00:00Z").toEpochMilli(), DeviceTools.parseWhen("2026-12-21T18:00-03:00"))
        assertNull(DeviceTools.parseWhen("amanhã"))
    }

    @Test fun aWordDocumentIsReadAsText() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("""<w:document><w:body><w:p><w:r><w:t>Contrato &amp; anexo</w:t></w:r></w:p><w:p><w:r><w:t>Cláusula 1</w:t></w:r></w:p></w:body></w:document>""".toByteArray())
            z.closeEntry()
        }
        assertEquals("Contrato & anexo\nCláusula 1", Attachments.docxText(out.toByteArray()))
    }

    @Test fun eachKindOfFileBecomesTheRightPart() {
        assertEquals("input_image", Attachment("a.jpg", "image/jpeg", byteArrayOf(1)).parts().single()["type"].toString().trim('"'))
        assertEquals("input_file", Attachment("a.pdf", "application/pdf", byteArrayOf(1)).parts().single()["type"].toString().trim('"'))
        assertTrue(Attachment("a.txt", "text/plain", text = "oi").parts().single().toString().contains("[File: a.txt]\\noi"))
        assertTrue(Attachment("a.zip", "application/zip", ByteArray(2_500_000)).parts().single().toString().contains("2.5 MB"))
    }
}
