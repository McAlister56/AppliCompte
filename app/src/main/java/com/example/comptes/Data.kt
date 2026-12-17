package com.example.comptes

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class Tx(val id: String, val kind: String, val amount: Double, val label: String, val date: String)
data class Fixed(val id: String, val name: String, val amount: Double)

data class State(val month: String, val fixed: List<Fixed>, val txs: List<Tx>, val fixedApplied: Boolean) {
    val balance: Double get() = txs.sumOf { if (it.kind == "SALARY") it.amount else -it.amount }
}

fun newId() = UUID.randomUUID().toString()

object Store {
    fun load(c: Context): State {
        val now = YearMonth.now().toString()
        val json = c.getSharedPreferences("comptes", 0).getString("state", null)
            ?: return State(now, emptyList(), emptyList(), false)
        val o = JSONObject(json)
        val f = o.getJSONArray("fixed")
        val t = o.getJSONArray("txs")
        return State(
            o.getString("month"),
            (0 until f.length()).map { i -> f.getJSONObject(i).let { Fixed(it.getString("id"), it.getString("name"), it.getDouble("amount")) } },
            (0 until t.length()).map { i -> t.getJSONObject(i).let { Tx(it.getString("id"), it.getString("kind"), it.getDouble("amount"), it.getString("label"), it.getString("date")) } },
            o.getBoolean("applied")
        )
    }

    fun save(c: Context, s: State) {
        val fixed = JSONArray()
        s.fixed.forEach { fixed.put(JSONObject().put("id", it.id).put("name", it.name).put("amount", it.amount)) }
        val txs = JSONArray()
        s.txs.forEach { txs.put(JSONObject().put("id", it.id).put("kind", it.kind).put("amount", it.amount).put("label", it.label).put("date", it.date)) }
        val o = JSONObject().put("month", s.month).put("applied", s.fixedApplied).put("fixed", fixed).put("txs", txs)
        c.getSharedPreferences("comptes", 0).edit().putString("state", o.toString()).commit()
    }

    /** Si le mois a changé : exporte le mois écoulé en Excel puis remet à zéro. */
    @Synchronized
    fun rollover(c: Context): State {
        val s = load(c)
        val now = YearMonth.now().toString()
        if (s.month == now) return s
        if (s.txs.isNotEmpty() && !Exporter.export(c, s)) return s // on garde les données si l'export échoue
        val n = State(now, s.fixed, emptyList(), false)
        save(c, n)
        return n
    }

    fun addSalary(s: State, amount: Double, label: String, d: LocalDate): State {
        val l = mutableListOf(Tx(newId(), "SALARY", amount, label.ifBlank { "Salaire" }, d.toString()))
        if (!s.fixedApplied) s.fixed.forEach { l += Tx(newId(), "FIXED", it.amount, it.name, d.toString()) }
        return s.copy(txs = s.txs + l, fixedApplied = true)
    }

    fun addExpense(s: State, amount: Double, label: String, d: LocalDate): State =
        s.copy(txs = s.txs + Tx(newId(), "EXPENSE", amount, label.ifBlank { "Dépense" }, d.toString()))
}

object Exporter {
    fun export(c: Context, s: State): Boolean = try {
        val name = "Compte-${s.month}.xlsx"
        val rows = mutableListOf<List<Any>>(listOf("Date", "Type", "Commerce / Libellé", "Montant (€)"))
        s.txs.sortedBy { it.date }.forEach {
            val d = LocalDate.parse(it.date)
            val date = "%02d/%02d/%d".format(d.dayOfMonth, d.monthValue, d.year)
            val type = when (it.kind) { "SALARY" -> "Salaire"; "FIXED" -> "Frais fixe"; else -> "Dépense" }
            rows += listOf(date, type, it.label, if (it.kind == "SALARY") it.amount else -it.amount)
        }
        rows += listOf("", "", "", "")
        rows += listOf("", "", "Solde final", s.balance)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        val out = uri?.let { c.contentResolver.openOutputStream(it) }
        if (out == null) false else { out.use { it.write(Xlsx.build(rows)) }; true }
    } catch (e: Exception) { false }
}

/** Écrit un fichier .xlsx minimal, sans dépendance. */
object Xlsx {
    private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun build(rows: List<List<Any>>): ByteArray {
        val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols><col min="1" max="1" width="14" customWidth="1"/><col min="2" max="2" width="14" customWidth="1"/><col min="3" max="3" width="30" customWidth="1"/><col min="4" max="4" width="16" customWidth="1"/></cols><sheetData>""")
        rows.forEachIndexed { r, row ->
            sb.append("<row r=\"${r + 1}\">")
            row.forEachIndexed { i, v ->
                val ref = "${'A' + i}${r + 1}"
                if (v is Number) sb.append("<c r=\"$ref\"><v>${"%.2f".format(java.util.Locale.US, v.toDouble())}</v></c>")
                else sb.append("<c r=\"$ref\" t=\"inlineStr\"><is><t>${esc(v.toString())}</t></is></c>")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            fun add(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            val h = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            add("[Content_Types].xml", h + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>")
            add("_rels/.rels", h + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
            add("xl/workbook.xml", h + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Compte\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>")
            add("xl/_rels/workbook.xml.rels", h + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>")
            add("xl/worksheets/sheet1.xml", sb.toString())
        }
        return bos.toByteArray()
    }
}
