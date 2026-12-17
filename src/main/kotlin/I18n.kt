import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.prefs.Preferences

enum class Lang(val code: String, val label: String) {
    EN("en", "EN"),
    ID("id", "ID"),
}

/**
 * Lightweight bilingual localization (English default, Bahasa Indonesia toggle).
 * Backed by Compose snapshot state so switching language recomposes the UI immediately
 * without re-scanning the connected phone.
 */
object I18n {
    private const val PREF_NODE = "id.devicescanner.app"
    private const val PREF_KEY = "language"

    private fun loadSaved(): Lang = runCatching {
        val saved = Preferences.userRoot().node(PREF_NODE).get(PREF_KEY, Lang.EN.code)
        Lang.entries.firstOrNull { it.code.equals(saved, ignoreCase = true) } ?: Lang.EN
    }.getOrDefault(Lang.EN)

    var current: Lang by mutableStateOf(loadSaved())

    val locale: Locale get() = if (current == Lang.EN) Locale.ENGLISH else Locale.forLanguageTag("id")

    /** Changes the active language and persists it via Java Preferences (without touching device files). */
    fun set(lang: Lang) {
        current = lang
        runCatching { Preferences.userRoot().node(PREF_NODE).put(PREF_KEY, lang.code) }
    }

    /** Temporarily switches language for the duration of [block] (useful in tests and exports). */
    fun <T> withLang(lang: Lang, block: () -> T): T {
        val prev = current
        current = lang
        return try { block() } finally { current = prev }
    }
}

fun t(en: String, id: String): String = if (I18n.current == Lang.EN) en else id
