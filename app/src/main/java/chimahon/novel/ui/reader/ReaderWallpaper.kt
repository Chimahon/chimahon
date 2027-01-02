package chimahon.novel.ui.reader

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import chimahon.novel.data.NovelReaderSettings
import kotlinx.coroutines.launch

@Composable
internal fun ReaderWallpaperControls(settings: NovelReaderSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by settings.wallpaper.collectAsState(initial = "")
    val percent by settings.wallpaperOpacity.collectAsState(initial = 30)
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                scope.launch { settings.setWallpaper(uri.toString()) }
            } catch (_: SecurityException) {
                Toast.makeText(context, "Choose an image that allows lasting access", Toast.LENGTH_SHORT).show()
            }
        }
    }
    Row {
        TextButton(onClick = { choose.launch(arrayOf("image/*")) }) {
            Text(if (current.isBlank()) "Choose background image" else "Change background image")
        }
        if (current.isNotBlank()) {
            TextButton(onClick = { scope.launch { settings.setWallpaper("") } }) { Text("Remove") }
        }
    }
    if (current.isNotBlank()) {
        var slider by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
        Text("Image opacity · ${slider.toInt()}%")
        Slider(
            value = slider,
            valueRange = 0f..100f,
            onValueChange = { slider = it },
            onValueChangeFinished = { scope.launch { settings.setWallpaperOpacity(slider.toInt()) } },
        )
        Text("In custom themes, use a transparent background such as #40000000 to see the image.")
    }
}
