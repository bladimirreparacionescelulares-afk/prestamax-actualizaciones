package com.vitrinapos.platform

import com.vitrinapos.data.PdfTable
import com.vitrinapos.data.PdfText
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition

/**
 * El texto de un PDF con su posición, con PDFBox (la computadora ya lo trae para los PDF de la app): cada letra con su
 * lugar; [PdfTable] las junta en palabras, líneas y columnas.
 */
object PdfBoxText {
    fun read(bytes: ByteArray): PdfText.Result {
        val doc = try { Loader.loadPDF(bytes) } catch (e: InvalidPasswordException) { throw IllegalStateException(PdfText.PASSWORD) }
            catch (e: java.io.IOException) { throw IllegalStateException(PdfText.NOT_PDF) }
        doc.use { d ->
            val runs = ArrayList<PdfTable.Run>()
            val stripper = object : PDFTextStripper() {
                override fun processTextPosition(t: TextPosition) {
                    val u = t.unicode ?: return
                    if (u.isBlank()) return
                    val size = t.fontSizeInPt.takeIf { it > 0f } ?: (t.heightDir * 1.4f)
                    val space = t.widthOfSpace.takeIf { !it.isNaN() && it > 0f } ?: 0f
                    runs += PdfTable.Run(currentPageNo, t.xDirAdj, t.yDirAdj, t.xDirAdj + t.widthDirAdj, size, u, space)
                }
            }
            stripper.sortByPosition = false
            stripper.getText(d)
            return PdfText.Result(runs, d.numberOfPages)
        }
    }
}
