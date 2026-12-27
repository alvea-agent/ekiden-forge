package ekiden.ingest

import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import java.nio.file.Path

/** 1ページ分の文字。行の順番はPDF内の描画順のまま。 */
data class PageText(val page: Int, val lines: List<String>)

/**
 * PDFから文字を取り出す。
 *
 * Note: PDFBoxを選んだのは、外字を私用領域の文字として残すため。
 * pypdfでは外字が黙って消え、「𠮷田」が「田」になった。
 */
fun readPdf(path: Path): List<PageText> = Loader.loadPDF(path.toFile()).use { document ->
    (1..document.numberOfPages).map { page ->
        val stripper = PDFTextStripper().apply {
            startPage = page
            endPage = page
        }
        PageText(page, stripper.getText(document).lines().map { it.trimEnd() })
    }
}
