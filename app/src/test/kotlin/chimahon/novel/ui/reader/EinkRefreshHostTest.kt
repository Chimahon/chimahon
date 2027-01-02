package chimahon.novel.ui.reader

import androidx.compose.ui.graphics.Color
import eu.kanade.presentation.theme.colorscheme.MonochromeColorScheme
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class EinkRefreshHostTest {

    @Test
    fun `trigger increments monotonically on interval 1 so rapid flashes are not dropped`() {
        val host = EinkRefreshHost()
        host.triggerId shouldBe 0

        host.trigger()
        host.triggerId shouldBe 1

        host.trigger()
        host.triggerId shouldBe 2
    }

    @Test
    fun `trigger respects page interval and triggerScroll bypasses interval`() {
        val host = EinkRefreshHost()
        host.setInterval(3)

        host.trigger()
        host.triggerId shouldBe 1

        host.trigger()
        host.triggerId shouldBe 1

        host.triggerScroll()
        host.triggerId shouldBe 2

        host.trigger()
        host.triggerId shouldBe 2

        host.trigger()
        host.triggerId shouldBe 3
    }

    @Test
    fun `setInterval clamps non-positive values to 1`() {
        val host = EinkRefreshHost()
        host.setInterval(0)

        host.trigger()
        host.trigger()
        host.triggerId shouldBe 2
    }

    @Test
    fun `einkFlashFirstColor starts with white for WHITE and WHITE_BLACK`() {
        einkFlashFirstColor(EinkRefreshColor.BLACK) shouldBe Color.Black
        einkFlashFirstColor(EinkRefreshColor.WHITE) shouldBe Color.White
        einkFlashFirstColor(EinkRefreshColor.WHITE_BLACK) shouldBe Color.White
    }

    @Test
    fun `resolveDictionaryTheme follows app theme polarity in app mode when eInkMode is on`() {
        val lightAppOnDarkSystem = eu.kanade.tachiyomi.ui.dictionary.resolveDictionaryTheme(
            themeMode = "app",
            customColor = 0,
            eInkMode = true,
            forceDefaultTheme = false,
            systemIsDark = true,
            appThemeMode = eu.kanade.domain.ui.model.ThemeMode.LIGHT,
            appAmoled = false,
            appColorTheme = 0xFF000000.toInt(),
        )
        lightAppOnDarkSystem.isDark shouldBe false

        val darkAppOnLightSystem = eu.kanade.tachiyomi.ui.dictionary.resolveDictionaryTheme(
            themeMode = "app",
            customColor = 0,
            eInkMode = true,
            forceDefaultTheme = false,
            systemIsDark = false,
            appThemeMode = eu.kanade.domain.ui.model.ThemeMode.DARK,
            appAmoled = false,
            appColorTheme = 0xFF000000.toInt(),
        )
        darkAppOnLightSystem.isDark shouldBe true
    }

    @Test
    fun `MonochromeColorScheme uses pure black and white without mid-grays`() {
        val light = MonochromeColorScheme.getColorScheme(
            isDark = false,
            isAmoled = false,
            overrideDarkSurfaceContainers = false,
        )
        light.background shouldBe Color.White
        light.surface shouldBe Color.White
        light.surfaceDim shouldBe Color.White
        light.secondaryContainer shouldBe Color.Black
        light.onSecondaryContainer shouldBe Color.White
        light.tertiary shouldBe Color.Black
        light.onTertiary shouldBe Color.White
        light.surfaceTint shouldBe Color.Transparent

        val dark = MonochromeColorScheme.getColorScheme(
            isDark = true,
            isAmoled = true,
            overrideDarkSurfaceContainers = false,
        )
        dark.background shouldBe Color.Black
        dark.surface shouldBe Color.Black
        dark.surfaceContainer shouldBe Color.Black
        dark.secondaryContainer shouldBe Color.White
        dark.onSecondaryContainer shouldBe Color.Black
        dark.tertiary shouldBe Color.White
        dark.onTertiary shouldBe Color.Black
        dark.surfaceTint shouldBe Color.Transparent
    }
}
