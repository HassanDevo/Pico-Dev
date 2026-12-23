package ai.picodev.desktop.theme

import ai.picodev.desktop.profile.DesktopAppearancePrefs
import ai.picodev.desktop.profile.DesktopThemeMode
import ai.picodev.i18n.appLayoutDirection
import ai.picodev.theme.Accent
import ai.picodev.theme.AppColors
import ai.picodev.theme.EtaAppearance
import ai.picodev.theme.FontScaleDefaults
import ai.picodev.theme.GlassStrength
import ai.picodev.theme.Palette
import ai.picodev.theme.SharedThemeState
import ai.picodev.theme.ThemeTokens
import ai.picodev.theme.adjustBlur
import ai.picodev.theme.asAppTheme
import ai.picodev.theme.homeChat
import ai.picodev.theme.seedColor
import ai.picodev.ui.chat.ComposerCornerRadius
import ai.picodev.ui.chat.ComposerMinEditorHeight
import ai.picodev.ui.chat.ComposerMinTotalHeight
import ai.picodev.ui.chat.HeaderMinHeight
import ai.picodev.ui.chat.MaxChatContentWidth
import ai.picodev.ui.chat.MaxEmptyContentWidth
import ai.picodev.ui.chat.eligibleHeaderItems
import ai.picodev.ui.chat.headerLayout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

class DesktopThemeTest {
    @Test
    fun classicLightAndDarkSchemesMeetContrastAndPublishToAppColors() {
        val classic = EtaAppearance()
        val lightTheme = lightColorScheme().homeChat(classic, dark = false).asAppTheme(false, "Eta Light")
        val darkTheme = darkColorScheme().homeChat(classic, dark = true).asAppTheme(true, "Eta Dark")

        val lightIssues = ThemeTokens.check(SharedThemeState.resolvedColors(lightTheme))
        val darkIssues = ThemeTokens.check(SharedThemeState.resolvedColors(darkTheme))
        assertTrue("Light theme contrast issues: $lightIssues", lightIssues.isEmpty())
        assertTrue("Dark theme contrast issues: $darkIssues", darkIssues.isEmpty())

        SharedThemeState.publish(lightTheme, darkTheme, useDark = false)
        assertFalse(SharedThemeState.isDark)
        assertEquals(Color(0xFFF7F7F7), AppColors.surface)

        SharedThemeState.publish(lightTheme, darkTheme, useDark = true)
        assertTrue(SharedThemeState.isDark)
        assertEquals(Color(0xFF141414), AppColors.surface)
        assertNotEquals(lightTheme.colors["surface"], darkTheme.colors["surface"])
    }

    @Test
    fun desktopMonetSeedFallsBackDeterministicallyToBlueWhenSystemAccentSelected() {
        for (palette in Palette.entries) {
            val systemAppearance = EtaAppearance(monet = true, palette = palette, accent = Accent.SYSTEM)
            assertEquals(Accent.BLUE.seed, systemAppearance.seedColor(sdk = 30) { error("Desktop sdk=30 must not query Android dynamic colors") })

            val greenAppearance = EtaAppearance(monet = true, palette = palette, accent = Accent.GREEN)
            assertEquals(Accent.GREEN.seed, greenAppearance.seedColor(sdk = 30) { error("Explicit accent must not query system primary") })
        }
    }

    @Test
    fun pureBlackAppliesToMonetDarkHomeChat() {
        val prefs = DesktopAppearancePrefs(
            themeMode = DesktopThemeMode.DARK,
            monet = true,
            palette = Palette.VIBRANT.name.lowercase(),
            accent = Accent.TEAL.name.lowercase(),
            pureBlack = true,
        )
        val appearance = prefs.toEtaAppearance()
        val darkBase = darkColorScheme(surface = Color(0xFF181920))
        val chat = darkBase.homeChat(appearance, dark = true)
        assertEquals(Color.Black, chat.surface)
        assertEquals(Color.Black, chat.background)
    }

    @Test
    fun fontScaleClampsAndDecouplesChatFromAppChrome() {
        assertEquals(FontScaleDefaults.APP_MIN, FontScaleDefaults.clampApp(0.2f), 0.0001f)
        assertEquals(FontScaleDefaults.APP_MAX, FontScaleDefaults.clampApp(2.5f), 0.0001f)
        assertEquals(FontScaleDefaults.CHAT_MIN, FontScaleDefaults.clampChat(0.1f), 0.0001f)
        assertEquals(FontScaleDefaults.CHAT_MAX, FontScaleDefaults.clampChat(3.0f), 0.0001f)

        val baseDensityScale = 1.25f
        val appScale = 1.30f
        val chatScale = 0.85f
        val effectiveMessageScale = FontScaleDefaults.forMessages(baseDensityScale * appScale, appScale, chatScale)
        assertEquals(baseDensityScale * chatScale, effectiveMessageScale, 0.0001f)
    }

    @Test
    fun rtlDirectionFollowsLanguageFlagNotOsLocale() {
        assertEquals(LayoutDirection.Ltr, appLayoutDirection(false))
        assertEquals(LayoutDirection.Rtl, appLayoutDirection(true))
    }

    @Test
    fun backdropProbeBlocksHeadlessSoftwareAndRecoverySwitch() {
        assertFalse(DesktopBackdropSupport.probeEffectsAvailable(allowLiveEffects = false, headless = false, renderApi = "OPENGL"))
        assertFalse(DesktopBackdropSupport.probeEffectsAvailable(allowLiveEffects = true, headless = true, renderApi = "OPENGL"))
        assertFalse(DesktopBackdropSupport.probeEffectsAvailable(allowLiveEffects = true, headless = false, renderApi = "SOFTWARE"))
        assertFalse(DesktopBackdropSupport.probeEffectsAvailable(allowLiveEffects = true, headless = false, renderApi = "software_compat"))
        assertFalse(DesktopBackdropSupport.isSoftwareRenderApi("METAL"))
        assertFalse(DesktopBackdropSupport.isSoftwareRenderApi("DIRECT3D"))
        assertTrue(DesktopBackdropSupport.isSoftwareRenderApi("SOFTWARE_FAST"))
    }

    @Test
    fun glassStrengthAdjustsBlurRadiusProportionally() {
        val base = GlassMaterials.puredThinGlass(isDark = false)
        val light = base.adjustBlur(GlassStrength.LIGHT.percent)
        val standard = base.adjustBlur(GlassStrength.STANDARD.percent)
        val strong = base.adjustBlur(GlassStrength.STRONG.percent)
        assertEquals(base.blurRadius.value * .45f, light.blurRadius.value, 0.001f)
        assertEquals(base.blurRadius.value, standard.blurRadius.value, 0.001f)
        assertEquals(base.blurRadius.value * 1.6f, strong.blurRadius.value, 0.001f)
    }

    @Test
    fun etaReconciledFrameMetricsAndHeaderOverflowRulesHold() {
        assertEquals(820.dp, MaxChatContentWidth)
        assertEquals(620.dp, MaxEmptyContentWidth)
        assertEquals(60.dp, HeaderMinHeight)
        assertEquals(120.dp, ComposerMinTotalHeight)
        assertEquals(56.dp, ComposerMinEditorHeight)
        assertEquals(24.dp, ComposerCornerRadius)

        val eligible = eligibleHeaderItems(
            listOf("newchat", "ide", "notes", "files", "run", "unknown"),
            notes = true,
            files = false,
            floating = true,
        )
        assertEquals(listOf("newchat", "ide", "notes"), eligible)

        val compact = headerLayout(listOf("newchat", "ide"), floating = false, telemetry = true, maxWidth = 200.dp, minimumCenter = 112.dp, talkBack = false)
        assertTrue(compact.compact)
        assertEquals(listOf("more"), compact.visible)
        assertEquals(listOf("newchat", "ide", "telemetry"), compact.hidden)

        val wide = headerLayout(listOf("newchat", "ide"), floating = false, telemetry = false, maxWidth = 640.dp, minimumCenter = 112.dp, talkBack = false)
        assertFalse(wide.compact)
        assertEquals(listOf("newchat", "more"), wide.visible)
        assertEquals(listOf("ide"), wide.hidden)
    }
}
