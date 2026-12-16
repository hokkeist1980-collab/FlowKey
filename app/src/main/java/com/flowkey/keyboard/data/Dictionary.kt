package com.flowkey.keyboard.data

import android.content.Context
import java.util.Locale
import kotlin.math.min

class Dictionary(context: Context) {

    private val ru: List<String> by lazy { load("dict_ru.txt", context) }
    private val en: List<String> by lazy { load("dict_en.txt", context) }
    private val ruSet: Set<String> by lazy { ru.toHashSet() }
    private val enSet: Set<String> by lazy { en.toHashSet() }

    // User-learned words (session + persisted via SettingsStore)
    private val userRu = linkedSetOf<String>()
    private val userEn = linkedSetOf<String>()

    private val prefs = context.getSharedPreferences("flowkey_user_dict", Context.MODE_PRIVATE)

    init {
        loadUserWords()
    }

    private fun load(name: String, context: Context): List<String> {
        return try {
            context.assets.open(name).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.length >= 2 }
                    .toList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadUserWords() {
        prefs.getString("ru", "")?.split('\n')?.forEach { w ->
            val t = w.trim().lowercase(Locale.ROOT)
            if (t.length >= 2) userRu.add(t)
        }
        prefs.getString("en", "")?.split('\n')?.forEach { w ->
            val t = w.trim().lowercase(Locale.ROOT)
            if (t.length >= 2) userEn.add(t)
        }
    }

    fun learn(word: String, language: String) {
        val w = normalize(word)
        if (w.length < 3) return
        val set = if (language == "ru") userRu else userEn
        if (set.add(w)) {
            // keep bounded
            while (set.size > MAX_USER_WORDS) set.remove(set.first())
            val key = if (language == "ru") "ru" else "en"
            prefs.edit().putString(key, set.joinToString("\n")).apply()
        }
    }

    fun suggest(prefix: String, language: String, limit: Int = 3): List<String> {
        val p = normalize(prefix)
        if (p.isEmpty()) return emptyList()

        val base = if (language == "ru") ru else en
        val user = if (language == "ru") userRu else userEn
        val result = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        fun add(word: String) {
            if (seen.add(word) && word != p && result.size < limit) result.add(word)
        }

        // 1) User words starting with prefix (most relevant)
        for (w in user.toList().asReversed()) {
            if (w.startsWith(p)) add(w)
            if (result.size >= limit) return result
        }

        // 2) Common words starting with prefix
        for (w in base) {
            if (w.startsWith(p)) {
                add(w)
                if (result.size >= limit) return result
            }
        }

        // 3) Fuzzy/autocorrect for typed word
        if (p.length >= 3 && result.size < limit) {
            val maxDist = if (p.length >= 5) 2 else 1
            val candidates = ArrayList<Pair<Int, String>>(8)
            for (w in user) {
                val d = boundedLevenshtein(p, w, maxDist) ?: continue
                if (d > 0) candidates.add(d to w)
            }
            for (w in base) {
                val d = boundedLevenshtein(p, w, maxDist) ?: continue
                if (d > 0) {
                    candidates.add(d to w)
                    if (candidates.size >= 30) break
                }
            }
            candidates.sortWith(compareBy({ it.first }, { it.second.length }))
            for ((_, w) in candidates) {
                add(w)
                if (result.size >= limit) return result
            }
        }

        // 4) Contains fallback
        if (result.size < limit && p.length >= 3) {
            for (w in base) {
                if (w.contains(p) && !w.startsWith(p)) {
                    add(w)
                    if (result.size >= limit) return result
                }
            }
        }

        return result
    }

    fun autoCorrect(word: String, language: String): String? {
        val p = normalize(word)
        if (p.length < 4) return null
        val base = if (language == "ru") ru else en
        val user = if (language == "ru") userRu else userEn

        // Don't correct known/user words.
        if (user.contains(p)) return null
        val baseSet = if (language == "ru") ruSet else enSet
        if (baseSet.contains(p)) return null

        val maxDist = 1
        var best: String? = null
        var bestScore = Int.MAX_VALUE
        for (w in user) {
            val d = boundedLevenshtein(p, w, maxDist) ?: continue
            if (d in 1 until bestScore) {
                bestScore = d
                best = w
            }
        }
        var seen = 0
        for (w in base) {
            val d = boundedLevenshtein(p, w, maxDist) ?: continue
            if (d == 1) {
                // Prefer first match in frequency-ordered list.
                if (best == null || bestScore > 1) return w
            }
            seen++
            if (seen > 200) break
        }
        return best
    }

    private fun normalize(s: String): String = s.trim().lowercase(Locale.ROOT)

    /**
     * Levenshtein distance with early exit. Returns null if distance > maxDist.
     */
    private fun boundedLevenshtein(a: String, b: String, maxDist: Int): Int? {
        val la = a.length
        val lb = b.length
        if (kotlin.math.abs(la - lb) > maxDist) return null
        if (a == b) return 0

        var prev = IntArray(lb + 1) { it }
        var curr = IntArray(lb + 1)
        for (i in 1..la) {
            curr[0] = i
            var rowMin = curr[0]
            val ca = a[i - 1]
            var jStart = maxOf(1, i - maxDist)
            var jEnd = minOf(lb, i + maxDist)
            // fill left of window
            if (jStart > 1) curr[jStart - 1] = maxDist + 1
            for (j in jStart..jEnd) {
                val cost = if (ca == b[j - 1]) 0 else 1
                val del = prev[j] + 1
                val ins = curr[j - 1] + 1
                val sub = prev[j - 1] + cost
                val v = min(min(del, ins), sub)
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            // fill right side
            for (j in (jEnd + 1)..lb) curr[j] = maxDist + 1
            if (rowMin > maxDist) return null
            val tmp = prev; prev = curr; curr = tmp
        }
        val d = prev[lb]
        return if (d <= maxDist) d else null
    }

    companion object {
        private const val MAX_USER_WORDS = 500
    }
}
