package chimahon.audio

import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup

/** Built-ins are resolved only when audio is requested. Custom URL sources stay independent. */
object PronunciationSources {
    private const val PREFIX = "chimahon-audio://"
    private val pod = setOf(
        "afrikaans", "arabic", "bulgarian", "dutch", "filipino", "finnish", "french", "german",
        "greek", "hebrew", "hindi", "hungarian", "indonesian", "italian", "japanese", "persian",
        "polish", "portuguese", "romanian", "russian", "spanish", "swahili", "swedish", "thai",
        "urdu", "vietnamese",
    )
    private val classroom = setOf("cantonese", "chinese", "czech", "danish", "english", "korean", "norwegian", "turkish")

    private fun language(code: String) = Locale.forLanguageTag(code.replace('_', '-').ifBlank { "ja" })

    private fun site(locale: Locale): String? {
        val name = locale.getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT)
        return when (name) {
            in pod -> "${name}pod101"
            in classroom -> "${name}class101"
            else -> null
        }
    }

    fun defaults(code: String): List<WordAudioSource> {
        val locale = language(code)
        val lang = locale.language
        fun source(id: String, name: String) = WordAudioSource(
            id = "$id-$lang", name = name, url = "$PREFIX$id/$lang", isDefault = true,
        )
        return if (lang == "ja") {
            listOf(source("pod", "JapanesePod101"), source("jisho", "Jisho.org"))
        } else {
            buildList {
                add(source("lingua", "Lingua Libre"))
                add(source("wiki", "Wiktionary"))
                if (site(locale) != null) add(source("pod", "LanguagePod101"))
            }
        }
    }

    fun isPreset(source: WordAudioSource) = source.isDefault && source.url.startsWith(PREFIX)

    fun resolve(source: WordAudioSource, term: String, reading: String, fetch: (Request) -> String?): List<String> {
        val locale = language(source.url.substringAfterLast('/'))
        val provider = source.url.removePrefix(PREFIX).substringBefore('/')
        if (provider == "wiki" || provider == "lingua") {
            val escaped = term.replace(Regex("""[\\^$.*+?(){}\[\]|/]""")) { "\\${it.value}" }
            val search = if (provider == "lingua") {
                val iso = runCatching { locale.getISO3Language() }.getOrNull() ?: return emptyList()
                "intitle:/-${escaped}\\.wav$/i incategory:\"Lingua_Libre_pronunciation-$iso\""
            } else {
                "intitle:/^${locale.language}(-[a-z]{2})?-${escaped}[0-9]*\\.ogg$/i"
            }
            val url = "https://commons.wikimedia.org/w/api.php".toHttpUrl().newBuilder()
                .addQueryParameter("action", "query").addQueryParameter("format", "json")
                .addQueryParameter("formatversion", "2").addQueryParameter("generator", "search")
                .addQueryParameter("gsrsearch", search).addQueryParameter("gsrnamespace", "6")
                .addQueryParameter("prop", "imageinfo").addQueryParameter("iiprop", "url").build()
            val response = fetch(Request.Builder().url(url).build()) ?: return emptyList()
            return Json.parseToJsonElement(response).jsonObject["query"]?.jsonObject?.get("pages")?.jsonArray
                .orEmpty().mapNotNull { page ->
                    page.jsonObject["imageinfo"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.content
                }.filter { it.startsWith("https://upload.wikimedia.org/") }
        }
        val request = when (provider) {
            "jisho" -> Request.Builder().url("https://jisho.org/search/".toHttpUrl().newBuilder().addPathSegment(term).build())
            "pod" -> {
                val host = site(locale) ?: return emptyList()
                Request.Builder().url("https://www.$host.com/learningcenter/reference/dictionary_post")
                    .post(FormBody.Builder().add("post", "dictionary_reference").add("match_type", "exact")
                        .add("search_query", term).add("vulgar", "true").build())
            }
            else -> return emptyList()
        }.build()
        val document = Jsoup.parse(fetch(request) ?: return emptyList(), request.url.toString())
        val rows = if (provider == "jisho") {
            listOfNotNull(document.getElementById("audio_$term:$reading") ?: document.getElementById("audio_$term:$term"))
        } else {
            document.select(".dc-result-row").filter { row ->
                val kana = row.selectFirst(".dc-vocab_kana")?.text()
                row.selectFirst(".dc-vocab")?.text() == term &&
                    (locale.language != "ja" || reading.isBlank() || term == reading || reading == kana)
            }
        }
        return rows.mapNotNull { it.selectFirst("source[src]")?.absUrl("src") }
            .filter { it.startsWith("https://") }.distinct()
    }
}
