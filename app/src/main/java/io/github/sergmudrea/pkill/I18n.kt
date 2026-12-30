package io.github.sergmudrea.pkill

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * All user-visible texts live in plain JSON files: assets/i18n/<code>.json (built in: en, ru) and
 * <storeDir>/i18n/<code>.json (translations the user imported). Each file is
 * { "_language": "Deutsch", "_code": "de", "key": "text with {0} placeholders", ... }.
 * English is the main language and the fallback for any key a translation lacks.
 */
object I18n {
    const val SYSTEM = "system"
    const val MAIN = "en"

    data class Language(val code: String, val name: String, val builtIn: Boolean, val keys: Int)

    @Volatile private var current: Map<String, String> = emptyMap()
    @Volatile private var fallback: Map<String, String> = emptyMap()
    @Volatile var code: String = MAIN
        private set

    private lateinit var app: Context

    fun parse(text: String): Map<String, String> {
        val o = JSONObject(text)
        val m = HashMap<String, String>(o.length())
        o.keys().forEach { k -> if (!o.isNull(k)) m[k] = o.optString(k) }
        return m
    }

    private fun userDir(ctx: Context) = File(Graph.storeDir(ctx), "i18n").apply { mkdirs() }

    private fun readBuiltIn(ctx: Context, code: String): Map<String, String>? = runCatching {
        ctx.assets.open("i18n/$code.json").bufferedReader().use { parse(it.readText()) }
    }.getOrNull()

    private fun readUser(ctx: Context, code: String): Map<String, String>? = runCatching {
        val f = File(userDir(ctx), "$code.json")
        if (f.exists()) parse(f.readText()) else null
    }.getOrNull()

    private fun builtInCodes(ctx: Context): List<String> =
        ctx.assets.list("i18n")?.filter { it.endsWith(".json") }?.map { it.removeSuffix(".json") }?.sorted() ?: listOf(MAIN)

    /** Picks the language: "system" → the phone's language if a translation exists, else English. */
    fun resolve(ctx: Context, pref: String): String {
        val available = languages(ctx).map { it.code }.toSet()
        if (pref != SYSTEM && pref in available) return pref
        val sys = Locale.getDefault().language
        return if (pref == SYSTEM && sys in available) sys else MAIN
    }

    fun init(ctx: Context, pref: String) {
        app = ctx.applicationContext
        fallback = readBuiltIn(app, MAIN) ?: emptyMap()
        code = resolve(app, pref)
        current = if (code == MAIN) fallback else (readUser(app, code) ?: readBuiltIn(app, code) ?: fallback)
    }

    /** For unit tests: load from files on disk. */
    fun initFromFiles(main: File, lang: File? = null) {
        fallback = parse(main.readText())
        current = lang?.let { parse(it.readText()) } ?: fallback
        code = current["_code"] ?: MAIN
    }

    fun languages(ctx: Context): List<Language> {
        val out = LinkedHashMap<String, Language>()
        for (c in builtInCodes(ctx)) {
            val m = readBuiltIn(ctx, c) ?: continue
            out[c] = Language(c, m["_language"] ?: c, true, m.keys.count { !it.startsWith("_") })
        }
        userDir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }?.forEach { f ->
            val m = runCatching { parse(f.readText()) }.getOrNull() ?: return@forEach
            val c = f.name.removeSuffix(".json")
            out[c] = Language(c, m["_language"] ?: c, false, m.keys.count { !it.startsWith("_") })
        }
        return out.values.toList()
    }

    /** Saves a translation file the user picked. Returns the language code. */
    fun import(ctx: Context, text: String): Language {
        val m = parse(text)
        val c = (m["_code"] ?: "").trim().lowercase()
        require(Regex("^[a-z]{2,3}(-[a-z0-9]{2,8})?$").matches(c)) { "\"_code\" must be a language code like \"de\" or \"pt-br\"" }
        require(c != MAIN) { "English is built in; give the translation another \"_code\"" }
        File(userDir(ctx), "$c.json").writeText(text)
        return Language(c, m["_language"] ?: c, false, m.keys.count { !it.startsWith("_") })
    }

    fun remove(ctx: Context, code: String) {
        File(userDir(ctx), "$code.json").delete()
    }

    /** Every key with its English text: the template a translator starts from. */
    fun template(ctx: Context, code: String = MAIN): String {
        val base = readBuiltIn(ctx, MAIN) ?: emptyMap()
        val src = if (code == MAIN) base else (readUser(ctx, code) ?: readBuiltIn(ctx, code) ?: base)
        val o = JSONObject()
        o.put("_language", src["_language"] ?: "English")
        o.put("_code", src["_code"] ?: code)
        base.keys.filter { !it.startsWith("_") }.sorted().forEach { k -> o.put(k, src[k] ?: base[k]) }
        return o.toString(1)
    }

    fun missing(ctx: Context, code: String): Int {
        val base = readBuiltIn(ctx, MAIN) ?: return 0
        val m = readUser(ctx, code) ?: readBuiltIn(ctx, code) ?: return 0
        return base.keys.count { !it.startsWith("_") && it !in m }
    }

    fun get(key: String): String = current[key] ?: fallback[key] ?: key

    fun format(pattern: String, args: Array<out Any?>): String {
        if (!pattern.contains('{')) return pattern
        val sb = StringBuilder(pattern.length + 16)
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            if (c == '{' && i + 1 < pattern.length && pattern[i + 1] == '{') { sb.append('{'); i += 2; continue }
            if (c == '}' && i + 1 < pattern.length && pattern[i + 1] == '}') { sb.append('}'); i += 2; continue }
            if (c == '{') {
                val end = pattern.indexOf('}', i)
                val n = if (end > i) pattern.substring(i + 1, end).toIntOrNull() else null
                if (n != null) {
                    sb.append(if (n in args.indices) args[n].toString() else "")
                    i = end + 1
                    continue
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }
}

/** Translated text for [key]; {0}, {1}… are replaced with [args]. */
fun tr(key: String, vararg args: Any?): String = I18n.format(I18n.get(key), args)
