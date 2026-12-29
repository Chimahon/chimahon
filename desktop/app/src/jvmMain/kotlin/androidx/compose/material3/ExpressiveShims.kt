package androidx.compose.material3

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Desktop shims for Material3 expressive APIs missing in CMP 1.9.0. They render
 * a standard FAB-like surface (visual parity, not behavior).
 */
@Composable
fun MaterialExpressiveTheme(
    colorScheme: ColorScheme? = null,
    motionScheme: Any? = null,
    shapes: Shapes? = null,
    typography: Typography? = null,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = colorScheme ?: MaterialTheme.colorScheme,
        shapes = shapes ?: MaterialTheme.shapes,
        typography = typography ?: MaterialTheme.typography,
        content = content,
    )
}

@Composable
fun DesktopExpressiveFab(
    text: @Composable () -> Unit,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    expanded: Boolean,
    modifier: Modifier,
    containerColor: Color,
    contentColor: Color,
) {
    val bg = if (containerColor == Color.Unspecified) MaterialTheme.colorScheme.primaryContainer else containerColor
    val fg = if (contentColor == Color.Unspecified) MaterialTheme.colorScheme.onPrimaryContainer else contentColor
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = bg,
        contentColor = fg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            if (expanded) {
                Spacer(Modifier.width(8.dp))
                text()
            }
        }
    }
}

@Composable
fun ExtendedFloatingActionButton(
    text: @Composable () -> Unit,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    expanded: Boolean = true,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
) {
    DesktopExpressiveFab(text, icon, onClick, expanded, modifier, containerColor, contentColor)
}
