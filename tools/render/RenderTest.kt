// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View.MeasureSpec
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.*
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-rUS-w390dp-h844dp-xhdpi")
class RenderTest {
    private fun capture(name: String, dark: Boolean = true, bold: Boolean = false, rtl: Boolean = false,
                        content: @Composable (ComponentActivity) -> Unit) {
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = owner.get()
        try {
            assertEquals(if (rtl) "ar" else "en", activity.resources.configuration.locales[0].language)
            activity.setContent {
                val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    RibatTheme(dark, 0, bold) {
                        Surface(Modifier.fillMaxSize(), color = paper) { content(activity) }
                    }
                }
            }
            val view = activity.window.decorView
            val w = if (rtl) 720 else 780
            val h = if (name.startsWith("ar-phone")) 1600 else if (name.endsWith("controls")) 1936 else 1688
            fun size(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)
            view.measure(size(w), size(h))
            view.layout(0, 0, w, h)
            val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val colors = mutableSetOf<Int>()
            for (x in 0 until w step 5) for (y in 0 until h step 5) colors += image.getPixel(x, y)
            assertTrue("Blank render of $name", colors.size > 18)
            val dir = File(requireNotNull(System.getProperty("ribat.screens"))).apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            image.recycle()
        } finally {
            owner.pause().stop().destroy()
        }
    }

    private val pages = listOf("https://www.nasa.gov/science", "https://archive.org/details")

    @Composable
    private fun Home(privateMode: Boolean = false, recent: List<String> = pages) {
        val profile = remember { Profile("profile", "Default") }
        StartPage(profile, privateMode, 3, 705, recent.isNotEmpty(), recent, {}, {}, {},
            { _, _ -> false }, {}, {})
    }

    @Composable
    private fun Controls() {
        Column(Modifier.padding(14.dp)) {
            Chrome("https://www.example.org/path", false, true, false, false, 3, Modifier, {}, {}, {}, {})
            Spacer(Modifier.height(14.dp))
            ActionMenu(true, false, false, true, false, false, {}, {}, {}, {}, {}, {}, {})
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (i in pages.indices) Box(Modifier.weight(1f)) {
                    TabCard(domain(pages[i]), domain(pages[i]), tr(R.string.work), hues[i],
                        i == 0, false, null, {}, {}, {})
                }
            }
        }
    }

    @Test fun restingSurfaces() {
        capture("home") { Home(recent = emptyList()) }
        capture("paper", dark = false) { Home() }
        capture("neo", bold = true) { Home() }
        capture("private") { Home(true, emptyList()) }
        capture("blocked") {
            EmptyPage(Glyph.Shield, tr(R.string.blocked), tr(R.string.block_quota), tr(R.string.go_back)) {}
        }
    }

    @Test fun settingsAndControls() {
        capture("controls") { Controls() }
        capture("appearance") { activity ->
            Column(Modifier.padding(18.dp)) {
                Text(tr(R.string.settings), style = titleStyle)
                Spacer(Modifier.height(18.dp))
                AppearancePage(remember { Appearance(activity) }, {})
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            capture("focus") { activity ->
                val controller = remember { FocusController.acquire(activity.application, scope, { null }, {}) }
                Box(Modifier.padding(18.dp)) { FocusSettings(controller) }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h844dp-xhdpi")
    fun arabic() {
        capture("ar", rtl = true) { Home() }
        capture("ar-controls", rtl = true) { Controls() }
        capture("ar-offline", rtl = true) {
            EmptyPage(Glyph.Error, tr(R.string.offline), tr(R.string.error_hint), tr(R.string.retry)) {}
        }
        capture("ar-settings", rtl = true) { activity ->
            Box(Modifier.padding(18.dp)) { AppearancePage(remember { Appearance(activity) }, {}) }
        }
    }

    @Test fun voicePanels() {
        capture("voice") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VoiceControls(com.ribat.core.VoiceSettings(), "missing", false, true, "off", false, { _, _ -> }, {})
                VoiceControls(com.ribat.core.VoiceSettings(true), "ready", true, true, "filtered", true, { _, _ -> }, {})
                Chrome("https://example.org", false, true, false, false, 2, Modifier, {}, {}, {}, {},
                    voiceStatus("protected", "ready"))
            }
        }
    }

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h844dp-xhdpi")
    fun arabicVoicePanel() {
        capture("ar-voice", rtl = true) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VoiceControls(com.ribat.core.VoiceSettings(true, true), "ready", true, true, "filtered", false,
                    { _, _ -> }, {})
                Chrome("https://example.org", false, true, false, false, 2, Modifier, {}, {}, {}, {},
                    voiceStatus("filtered", "ready"))
            }
        }
    }

    private fun vision(rtl: Boolean) {
        capture(if (rtl) "ar-vision" else "vision", rtl = rtl) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VisualControls(com.ribat.core.VisionMode.BALANCED, "missing", false, true, false, {}, {})
                VisualControls(com.ribat.core.VisionMode.STRICT, "ready", true, true, true, {}, {})
                Chrome("https://example.org", false, true, false, false, 2, Modifier, {}, {}, {}, {},
                    visualStatus("blocked", "ready"))
            }
        }
    }

    @Test fun visualPanel() = vision(false)

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h844dp-xhdpi")
    fun arabicVisualPanel() = vision(true)

    @Test fun appearanceDefaultsAndPersistence() {
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val initial = Appearance(owner.get())
        assertEquals(ThemeMode.DARK, initial.theme)
        assertFalse(initial.bold || initial.top)
        initial.update(ThemeMode.LIGHT, 1, above = true, outlined = true)
        val restored = Appearance(owner.get())
        assertEquals(ThemeMode.LIGHT, restored.theme)
        assertEquals(1, restored.accent)
        assertTrue(restored.bold && restored.top)
        owner.pause().stop().destroy()
    }

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h800dp-xhdpi")
    fun remountSettingsAfterVoicePolicyChange() {
        // Use separate compositions, as happens across a readiness transition.
        val scroll = androidx.compose.foundation.ScrollState(840)
        for (enabled in listOf(false, true)) {
            capture("ar-phone-scroll-$enabled", rtl = true) { activity ->
                Column(Modifier.padding(18.dp)) {
                    AppearancePage(remember { Appearance(activity) }, {}, scroll) {
                        VisualControls(com.ribat.core.VisionMode.BALANCED, "ready", false, true, false, {}, {})
                        VoiceControls(com.ribat.core.VoiceSettings(enabled), "ready", false, true, "waiting",
                            false, { _, _ -> }, {})
                    }
                }
            }
            assertEquals(840, scroll.value)
            assertTrue(scroll.maxValue > 840)
        }
    }

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h800dp-xhdpi")
    fun compactArabicHandset() {
        capture("ar-phone-home", rtl = true) { Home() }
        capture("ar-phone-settings", rtl = true) { activity ->
            Column(Modifier.padding(18.dp)) {
                AppearancePage(remember { Appearance(activity) }, {})
            }
        }
        capture("ar-phone-status", rtl = true) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((host, state) in listOf("google.com" to "waiting", "m.youtube.com" to "failed",
                    "httpbin.org" to "filtered")) {
                    Chrome("https://$host/", false, true, false, false, 12, Modifier, {}, {}, {}, {},
                        voiceStatus(state, "ready"))
                }
                Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusCaption("UTC · 2026-12-31T08:59:59")
                    StatusCaption(tr(R.string.verified_state, 238))
                    VoiceControls(com.ribat.core.VoiceSettings(true), "ready", false, true, "waiting",
                        false, { _, _ -> }, {})
                    VisualControls(com.ribat.core.VisionMode.STRICT, "invalid", false, true, true, {}, {},
                        "face:connect · SSLHandshakeException")
                }
            }
        }
    }
}
