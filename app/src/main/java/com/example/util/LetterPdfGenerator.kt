package com.example.util

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.data.model.LetterEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.Locale

object LetterPdfGenerator {

    private const val PAGE_WIDTH = 595 // A4 width in points (72 dpi)
    private const val PAGE_HEIGHT = 842 // A4 height in points (72 dpi)
    private const val MARGIN_HORIZONTAL = 52f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN_HORIZONTAL * 2f)

    fun suggestedFileName(letter: LetterEntity): String {
        val cleanType = letter.letterType
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "Surat_Desa" }
        val cleanName = letter.citizenName
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "Warga" }
        return "${cleanType}_${cleanName}.pdf".take(80)
    }

    suspend fun writeLetterPdf(
        letter: LetterEntity,
        outputStream: OutputStream
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val document = PdfDocument()
            try {
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
                val page = document.startPage(pageInfo)
                drawLetterPage(page.canvas, letter)
                document.finishPage(page)
                document.writeTo(outputStream)
                outputStream.flush()
            } finally {
                document.close()
            }
        }
    }

    private fun drawLetterPage(canvas: Canvas, letter: LetterEntity) {
        canvas.drawColor(Color.WHITE)

        val serifRegular = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val sansRegular = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val sansBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

        val primaryText = Color.rgb(15, 23, 42)
        val secondaryText = Color.rgb(71, 85, 105)
        val accentGreen = Color.rgb(21, 128, 61)
        val borderGray = Color.rgb(203, 213, 225)
        val softBg = Color.rgb(248, 250, 252)

        val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            textAlign = Paint.Align.CENTER
        }

        var y = 54f

        // Kop Surat (Official Letterhead)
        centerPaint.typeface = serifBold
        centerPaint.textSize = 13f
        canvas.drawText("PEMERINTAH KABUPATEN REMBANG", PAGE_WIDTH / 2f, y, centerPaint)
        y += 17f

        centerPaint.textSize = 12f
        canvas.drawText("KECAMATAN SALE", PAGE_WIDTH / 2f, y, centerPaint)
        y += 19f

        centerPaint.textSize = 16f
        canvas.drawText("PEMERINTAH DESA BANGUNREJO", PAGE_WIDTH / 2f, y, centerPaint)
        y += 15f

        centerPaint.typeface = sansRegular
        centerPaint.textSize = 9.5f
        centerPaint.color = secondaryText
        canvas.drawText(
            "Kantor Digital Desa Bangunrejo • Kecamatan Sale, Kabupaten Rembang",
            PAGE_WIDTH / 2f,
            y,
            centerPaint
        )
        y += 14f

        // Classic double divider line under letterhead
        val thickLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            strokeWidth = 2.4f
        }
        val thinLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            strokeWidth = 0.8f
        }
        canvas.drawLine(MARGIN_HORIZONTAL, y, PAGE_WIDTH - MARGIN_HORIZONTAL, y, thickLinePaint)
        canvas.drawLine(MARGIN_HORIZONTAL, y + 3.5f, PAGE_WIDTH - MARGIN_HORIZONTAL, y + 3.5f, thinLinePaint)
        y += 30f

        // Letter Title & Underline
        val titleText = letter.letterType.uppercase(Locale.ROOT)
        centerPaint.color = primaryText
        centerPaint.typeface = serifBold
        centerPaint.textSize = 13.5f
        canvas.drawText(titleText, PAGE_WIDTH / 2f, y, centerPaint)
        val titleWidth = centerPaint.measureText(titleText)
        canvas.drawLine(
            (PAGE_WIDTH - titleWidth) / 2f,
            y + 3f,
            (PAGE_WIDTH + titleWidth) / 2f,
            y + 3f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = primaryText
                strokeWidth = 1.1f
            }
        )
        y += 18f

        centerPaint.typeface = sansRegular
        centerPaint.textSize = 10.5f
        centerPaint.color = secondaryText
        val numberLabel = "Nomor: ${letter.letterNumber.ifBlank { "-" }}"
        canvas.drawText(numberLabel, PAGE_WIDTH / 2f, y, centerPaint)
        y += 28f

        // Body text paint
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            typeface = serifRegular
            textSize = 11.2f
        }
        val bodyBoldPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText
            typeface = serifBold
            textSize = 11.2f
        }

        // Opening paragraph
        y = drawWrappedText(
            canvas = canvas,
            text = "Yang bertanda tangan di bawah ini Kepala Desa Bangunrejo, Kecamatan Sale, Kabupaten Rembang, dengan ini menerangkan bahwa:",
            x = MARGIN_HORIZONTAL,
            y = y,
            width = CONTENT_WIDTH.toInt(),
            paint = bodyPaint,
            lineSpacingMult = 1.3f
        )
        y += 16f

        // Biodata rows
        val labelX = MARGIN_HORIZONTAL + 12f
        val colonX = MARGIN_HORIZONTAL + 148f
        val valueX = MARGIN_HORIZONTAL + 160f
        val valueWidth = (PAGE_WIDTH - MARGIN_HORIZONTAL - valueX).toInt().coerceAtLeast(180)

        val rows = listOf(
            "Nama Lengkap" to letter.citizenName.ifBlank { "-" },
            "NIK" to letter.citizenNik.ifBlank { "-" },
            "Tempat / Tgl Lahir" to letter.citizenBirthInfo.ifBlank { "-" },
            "Jenis Kelamin" to letter.citizenGender.ifBlank { "-" },
            "Agama" to letter.citizenReligion.ifBlank { "-" },
            "Pekerjaan" to letter.citizenOccupation.ifBlank { "-" },
            "Alamat" to letter.citizenAddress.ifBlank { "-" },
            "Keperluan" to letter.purpose.ifBlank { "-" }
        )

        rows.forEachIndexed { index, (label, value) ->
            val useBoldValue = index == 0 || index == rows.lastIndex
            val valuePaint = if (useBoldValue) bodyBoldPaint else bodyPaint
            canvas.drawText(label, labelX, y + 12f, bodyPaint)
            canvas.drawText(":", colonX, y + 12f, bodyPaint)
            val nextY = drawWrappedText(
                canvas = canvas,
                text = value,
                x = valueX,
                y = y,
                width = valueWidth,
                paint = valuePaint,
                lineSpacingMult = 1.25f
            )
            y = maxOf(nextY, y + 16f) + 6f
        }

        y += 14f

        // Closing paragraph
        y = drawWrappedText(
            canvas = canvas,
            text = "Demikian surat keterangan ini dibuat dengan sebenarnya untuk dapat dipergunakan sebagaimana mestinya.",
            x = MARGIN_HORIZONTAL,
            y = y,
            width = CONTENT_WIDTH.toInt(),
            paint = bodyPaint,
            lineSpacingMult = 1.3f
        )

        if (letter.adminNotes.isNotBlank()) {
            y += 10f
            val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = secondaryText
                typeface = sansRegular
                textSize = 9.5f
            }
            y = drawWrappedText(
                canvas = canvas,
                text = "Catatan Verifikasi: ${letter.adminNotes}",
                x = MARGIN_HORIZONTAL,
                y = y,
                width = CONTENT_WIDTH.toInt(),
                paint = notePaint,
                lineSpacingMult = 1.25f
            )
        }

        // Signature and digital verification footer positioned cleanly
        val footerTop = maxOf(y + 28f, PAGE_HEIGHT - 210f)

        // Left: Digital Verification Badge / QR Grid
        val qrBoxSize = 68f
        val qrLeft = MARGIN_HORIZONTAL
        val qrTop = footerTop + 8f
        val qrRect = RectF(qrLeft, qrTop, qrLeft + qrBoxSize, qrTop + qrBoxSize)
        canvas.drawRoundRect(
            qrRect,
            6f,
            6f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = softBg }
        )
        canvas.drawRoundRect(
            qrRect,
            6f,
            6f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = borderGray
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
        )
        drawVerificationMatrix(
            canvas = canvas,
            left = qrLeft + 8f,
            top = qrTop + 8f,
            size = qrBoxSize - 16f,
            seedText = "${letter.letterNumber}|${letter.citizenNik}|${letter.citizenName}",
            color = primaryText
        )

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryText
            typeface = sansRegular
            textSize = 8.5f
        }
        canvas.drawText("Verifikasi Digital Desa Bangunrejo", qrLeft, qrTop + qrBoxSize + 13f, metaPaint)
        canvas.drawText(
            "Diterbitkan: ${letter.requestDate.ifBlank { "-" }}",
            qrLeft,
            qrTop + qrBoxSize + 24f,
            metaPaint
        )

        // Right: Signature block
        val signCenterX = PAGE_WIDTH - MARGIN_HORIZONTAL - 95f
        centerPaint.color = secondaryText
        centerPaint.typeface = sansRegular
        centerPaint.textSize = 10f
        canvas.drawText(
            "Ditetapkan di Desa Bangunrejo, ${letter.requestDate.ifBlank { "-" }}",
            signCenterX,
            footerTop,
            centerPaint
        )

        centerPaint.color = primaryText
        centerPaint.typeface = serifBold
        centerPaint.textSize = 11f
        canvas.drawText("Kepala Desa Bangunrejo", signCenterX, footerTop + 16f, centerPaint)

        // Electronic signature stamp box
        val stampRect = RectF(signCenterX - 78f, footerTop + 26f, signCenterX + 78f, footerTop + 62f)
        canvas.drawRoundRect(
            stampRect,
            6f,
            6f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(236, 253, 245)
            }
        )
        canvas.drawRoundRect(
            stampRect,
            6f,
            6f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(167, 243, 208)
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
        )

        centerPaint.color = accentGreen
        centerPaint.typeface = sansBold
        centerPaint.textSize = 9.5f
        canvas.drawText("Tanda Tangan Elektronik", signCenterX, footerTop + 42f, centerPaint)
        centerPaint.typeface = sansRegular
        centerPaint.textSize = 8.5f
        canvas.drawText("Terverifikasi Kantor Digital Desa", signCenterX, footerTop + 54f, centerPaint)

        centerPaint.color = primaryText
        centerPaint.typeface = serifBold
        centerPaint.textSize = 11f
        canvas.drawText("Pemerintah Desa Bangunrejo", signCenterX, footerTop + 80f, centerPaint)
    }

    private fun drawWrappedText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        width: Int,
        paint: TextPaint,
        lineSpacingMult: Float = 1.2f
    ): Float {
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, lineSpacingMult)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        return y + layout.height
    }

    private fun drawVerificationMatrix(
        canvas: Canvas,
        left: Float,
        top: Float,
        size: Float,
        seedText: String,
        color: Int
    ) {
        val grid = 9
        val cell = size / grid
        val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        var hash = seedText.hashCode().toLong()
        for (r in 0 until grid) {
            for (c in 0 until grid) {
                val isCornerFinder = (r < 3 && c < 3) || (r < 3 && c >= grid - 3) || (r >= grid - 3 && c < 3)
                val filled = if (isCornerFinder) {
                    val lr = if (r >= grid - 3) r - (grid - 3) else r
                    val lc = if (c >= grid - 3) c - (grid - 3) else c
                    lr == 0 || lr == 2 || lc == 0 || lc == 2 || (lr == 1 && lc == 1)
                } else {
                    hash = hash * 6364136223846793005L + 1442695040888963407L
                    ((hash ushr 32) and 1L) == 1L
                }
                if (filled) {
                    val x0 = left + c * cell
                    val y0 = top + r * cell
                    canvas.drawRect(x0 + 0.3f, y0 + 0.3f, x0 + cell - 0.3f, y0 + cell - 0.3f, cellPaint)
                }
            }
        }
    }
}
