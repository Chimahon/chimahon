package eu.kanade.tachiyomi.ui.dictionary

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import chimahon.novel.data.FontManager
import org.json.JSONArray
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private fun decodeOrder(raw: String): List<String> = runCatching {
    val array = JSONArray(raw)
    List(array.length()) { array.getString(it) }.distinct().take(255)
}.getOrDefault(emptyList())

internal fun fallbackFontPaths(context: Context, raw: String, primary: String): List<String> =
    decodeOrder(raw).filterNot { it == primary }.mapNotNull { name ->
        FontManager.getFontFile(context, name)?.absolutePath
    }

@Composable
internal fun FallbackFonts(imported: List<String>) {
    val order = remember { Injekt.get<DictionaryPreferences>().fallbackFonts() }
    val raw by order.collectAsState()
    val names = remember(raw, imported) { decodeOrder(raw).filter { it in imported } }
    fun save(next: List<String>) = order.set(JSONArray(next).toString())
    Column {
        Text("Fallback fonts · novels and dictionary")
        Text("Missing characters use these fonts in order. Import fonts above to add more.")
        names.forEachIndexed { index, name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. $name", modifier = Modifier.weight(1f))
                if (index > 0) {
                    TextButton(onClick = {
                        save(names.toMutableList().apply { add(index - 1, removeAt(index)) })
                    }) { Text("Up") }
                }
                TextButton(onClick = { save(names - name) }) { Text("Remove") }
            }
        }
        (imported - names.toSet()).forEach { name ->
            TextButton(onClick = { save(names + name) }, enabled = names.size < 255) { Text("+ $name") }
        }
    }
}
