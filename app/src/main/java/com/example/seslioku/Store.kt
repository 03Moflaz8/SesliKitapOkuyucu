package com.example.seslioku

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.ZipInputStream

data class Book(val id: String, val name: String)

class Store(private val c: Context) {
    val prefs = c.getSharedPreferences("okuyucu", Context.MODE_PRIVATE)
    private val dir = File(c.filesDir, "books").apply { mkdirs() }

    fun books() = prefs.all.keys.filter { it.startsWith("name_") }
        .map { Book(it.removePrefix("name_"), prefs.getString(it, "")!!) }
        .sortedByDescending { prefs.getLong("date_${it.id}", 0) }

    fun text(id: String) = File(dir, "$id.txt").readText()

    fun remove(id: String) {
        File(dir, "$id.txt").delete()
        prefs.edit().apply { listOf("name_", "date_", "pos_", "pct_", "voice_", "rate_", "pitch_").forEach { remove(it + id) } }.apply()
    }

    /** Arka plan iş parçacığında çağrılmalı. Metin uygulamanın özel alanına yazılır. */
    fun import(uri: Uri) {
        val name = c.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: "Belge"
        val tmp = File.createTempFile("imp", null, c.cacheDir)
        try {
            c.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val text = when (name.substringAfterLast('.').lowercase()) {
                "txt" -> txt(tmp.readBytes())
                "docx" -> docx(tmp)
                "pdf" -> pdf(tmp)
                else -> error("Desteklenmeyen dosya türü")
            }
            require(text.isNotBlank()) { "Metin bulunamadı. Taranmış PDF için OCR bu sürümde yok." }
            val id = UUID.randomUUID().toString()
            File(dir, "$id.txt").writeText(text)
            prefs.edit().putString("name_$id", name).putLong("date_$id", System.currentTimeMillis()).apply()
        } finally { tmp.delete() }
    }

    private fun txt(b: ByteArray): String {
        if (b.size > 1 && ((b[0] == (-1).toByte() && b[1] == (-2).toByte()) || (b[0] == (-2).toByte() && b[1] == (-1).toByte())))
            return String(b, Charsets.UTF_16)
        return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF") }
        catch (e: CharacterCodingException) { String(b, charset("windows-1254")) }
    }

    private fun docx(f: File): String = ZipInputStream(f.inputStream()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: error("Geçersiz DOCX")
            if (entry.name == "word/document.xml") break
        }
        val x = Xml.newPullParser().apply { setInput(zip, "UTF-8") }
        val out = StringBuilder()
        var inText = false
        while (x.next() != XmlPullParser.END_DOCUMENT) when (x.eventType) {
            XmlPullParser.START_TAG -> when (x.name) { "w:t" -> inText = true; "w:tab", "w:br" -> out.append(' ') }
            XmlPullParser.TEXT -> if (inText) out.append(x.text)
            XmlPullParser.END_TAG -> when (x.name) { "w:t" -> inText = false; "w:p" -> out.append('\n') }
        }
        out.toString()
    }

    private fun pdf(f: File): String {
        PDFBoxResourceLoader.init(c)
        return PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly()).use { d ->
            val s = PDFTextStripper()
            val pages = (1..d.numberOfPages).map { n ->
                s.startPage = n; s.endPage = n
                s.getText(d).replace(Regex("(\\p{L})-\\r?\\n(\\p{Ll})"), "$1$2")
                    .replace(Regex("(?<![.!?:\\r])\\r?\\n"), " ")
            }
            if (pages.all { it.isBlank() }) "" else pages.joinToString("\u000C\n")
        }
    }
}
