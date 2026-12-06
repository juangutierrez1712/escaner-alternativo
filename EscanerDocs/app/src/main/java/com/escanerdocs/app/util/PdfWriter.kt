package com.escanerdocs.app.util

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Escritor de PDF mínimo que incrusta las páginas como JPEG (filtro DCTDecode).
 * Así los PDF pesan casi lo mismo que las fotos, mucho menos que con PdfDocument de Android.
 */
class PdfWriter(file: File, private val pageCount: Int, private val title: String) : Closeable {

    /** Una página: los bytes JPEG, sus píxeles y dónde dibujarla dentro de la hoja (en puntos). */
    class Page(
        val jpeg: ByteArray,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val pageWidthPt: Float,
        val pageHeightPt: Float,
        val drawX: Float,
        val drawY: Float,
        val drawW: Float,
        val drawH: Float
    )

    private class CountingStream(out: OutputStream) : OutputStream() {
        private val inner = BufferedOutputStream(out, 64 * 1024)
        var count = 0L
            private set

        override fun write(b: Int) { inner.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { inner.write(b, off, len); count += len }
        override fun flush() = inner.flush()
        override fun close() = inner.close()
    }

    private val out = CountingStream(FileOutputStream(file))
    // Objetos: 1 catálogo, 2 árbol de páginas, 3 info; luego 3 objetos por página.
    private val totalObjects = 3 + pageCount * 3
    private val offsets = LongArray(totalObjects + 1)
    private var written = 0

    init {
        writeAscii("%PDF-1.4\n")
        out.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

        beginObject(1)
        writeAscii("<< /Type /Catalog /Pages 2 0 R >>\n")
        endObject()

        val kids = (0 until pageCount).joinToString(" ") { "${pageObj(it)} 0 R" }
        beginObject(2)
        writeAscii("<< /Type /Pages /Kids [$kids] /Count $pageCount >>\n")
        endObject()

        beginObject(3)
        writeAscii("<< /Title ${pdfString(title)} /Producer ${pdfString("Escáner Docs")} >>\n")
        endObject()
    }

    private fun pageObj(i: Int) = 4 + i * 3
    private fun imageObj(i: Int) = 5 + i * 3
    private fun contentObj(i: Int) = 6 + i * 3

    fun addPage(page: Page) {
        val i = written
        require(i < pageCount) { "Se agregaron más páginas de las declaradas" }

        beginObject(pageObj(i))
        writeAscii(
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${n(page.pageWidthPt)} ${n(page.pageHeightPt)}] " +
                "/Resources << /XObject << /Im0 ${imageObj(i)} 0 R >> /ProcSet [/PDF /ImageC] >> " +
                "/Contents ${contentObj(i)} 0 R >>\n"
        )
        endObject()

        beginObject(imageObj(i))
        writeAscii(
            "<< /Type /XObject /Subtype /Image /Width ${page.pixelWidth} /Height ${page.pixelHeight} " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${page.jpeg.size} >>\nstream\n"
        )
        out.write(page.jpeg)
        writeAscii("\nendstream\n")
        endObject()

        // En PDF el origen está abajo a la izquierda.
        val y = page.pageHeightPt - page.drawY - page.drawH
        val content = "q ${n(page.drawW)} 0 0 ${n(page.drawH)} ${n(page.drawX)} ${n(y)} cm /Im0 Do Q\n"
        val contentBytes = content.toByteArray(Charsets.US_ASCII)
        beginObject(contentObj(i))
        writeAscii("<< /Length ${contentBytes.size} >>\nstream\n")
        out.write(contentBytes)
        writeAscii("\nendstream\n")
        endObject()

        written++
    }

    override fun close() {
        try {
            check(written == pageCount) { "Faltan páginas por escribir" }
            val xrefStart = out.count
            val sb = StringBuilder()
            sb.append("xref\n0 ${totalObjects + 1}\n")
            sb.append("0000000000 65535 f \n")
            for (obj in 1..totalObjects) {
                sb.append(String.format(Locale.US, "%010d 00000 n \n", offsets[obj]))
            }
            sb.append("trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R /Info 3 0 R >>\n")
            sb.append("startxref\n$xrefStart\n%%EOF\n")
            writeAscii(sb.toString())
            out.flush()
        } finally {
            out.close()
        }
    }

    private fun beginObject(num: Int) {
        offsets[num] = out.count
        writeAscii("$num 0 obj\n")
    }

    private fun endObject() = writeAscii("endobj\n")

    private fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))

    private fun n(v: Float) = String.format(Locale.US, "%.2f", v)

    /** Cadena PDF en UTF-16BE (hexadecimal) para soportar tildes y eñes. */
    private fun pdfString(s: String): String {
        val bytes = s.toByteArray(Charsets.UTF_16BE)
        val hex = StringBuilder("<FEFF")
        for (b in bytes) hex.append(String.format(Locale.US, "%02X", b.toInt() and 0xFF))
        return hex.append(">").toString()
    }
}
