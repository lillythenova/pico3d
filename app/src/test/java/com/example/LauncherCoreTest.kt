package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.example.launcher.AppClassifier
import com.example.launcher.AppRepository
import com.example.launcher.LauncherApp
import com.example.launcher.LauncherCategory
import com.example.launcher.LauncherPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LauncherCoreTest {

    private fun fakeApp(
        pkg: String,
        label: String,
        cat: LauncherCategory = LauncherCategory.TOOLS,
        isSystem: Boolean = false
    ) = LauncherApp(
        key = "$pkg/.MainActivity",
        packageName = pkg,
        activityName = "$pkg.MainActivity",
        label = label,
        sortLetter = AppClassifier.sortLetterFor(label),
        category = cat,
        isSystemApp = isSystem,
        shortcuts = emptyList()
    )

    @Test
    fun classifier_routesCategoriesDeterministically() {
        assertEquals(
            LauncherCategory.GAMES,
            AppClassifier.classify("com.supercell.clash", "Clash", ApplicationInfo.CATEGORY_GAME)
        )
        assertEquals(
            LauncherCategory.SOCIAL,
            AppClassifier.classify("com.whatsapp", "WhatsApp", ApplicationInfo.CATEGORY_SOCIAL)
        )
        assertEquals(
            LauncherCategory.SOCIAL,
            AppClassifier.classify("com.android.dialer", "Phone", ApplicationInfo.CATEGORY_UNDEFINED)
        )
        assertEquals(
            LauncherCategory.MEDIA,
            AppClassifier.classify("com.google.android.GoogleCamera", "Camera", ApplicationInfo.CATEGORY_IMAGE)
        )
        assertEquals(
            LauncherCategory.MEDIA,
            AppClassifier.classify("com.spotify.music", "Spotify", ApplicationInfo.CATEGORY_AUDIO)
        )
        assertEquals(
            LauncherCategory.TOOLS,
            AppClassifier.classify("com.openai.chatgpt", "ChatGPT", ApplicationInfo.CATEGORY_UNDEFINED)
        )
        assertEquals(
            LauncherCategory.TOOLS,
            AppClassifier.classify("com.brave.browser", "Brave", ApplicationInfo.CATEGORY_SOCIAL)
        )
        assertEquals(
            LauncherCategory.TOOLS,
            AppClassifier.classify("com.example.launcher", "Launcher settings", ApplicationInfo.CATEGORY_SOCIAL)
        )
        assertEquals(
            LauncherCategory.TOOLS,
            AppClassifier.classify("com.example.calculator", "Calculator", ApplicationInfo.CATEGORY_PRODUCTIVITY)
        )
        assertEquals(
            LauncherCategory.MISC,
            AppClassifier.classify("com.alibaba.aliexpresshd", "AliExpress", ApplicationInfo.CATEGORY_UNDEFINED)
        )
        assertEquals(
            LauncherCategory.MISC,
            AppClassifier.classify("pl.inpost.inmobile", "InPost", ApplicationInfo.CATEGORY_UNDEFINED)
        )

        val apps = listOf(
            fakeApp("com.random.zzz", "Zzz Utility"),
            fakeApp("com.android.dialer", "Phone", LauncherCategory.SOCIAL),
            fakeApp("com.android.camera2", "Camera", LauncherCategory.MEDIA),
            fakeApp("app.vanadium.browser", "Vanadium", LauncherCategory.TOOLS),
            fakeApp("com.android.settings", "Settings", LauncherCategory.TOOLS, isSystem = true),
            fakeApp("com.android.messaging", "Messages", LauncherCategory.SOCIAL),
            fakeApp("com.spotify.music", "Music", LauncherCategory.MEDIA)
        )
        val seeded = AppClassifier.seedDefaultFavorites(apps, 5)
        assertEquals(5, seeded.size)
        assertTrue("Phone should be prioritized in seeded favorites", seeded.contains("com.android.dialer/.MainActivity"))
        assertTrue("Camera should be prioritized in seeded favorites", seeded.contains("com.android.camera2/.MainActivity"))
        assertTrue("Browser should be prioritized in seeded favorites", seeded.contains("app.vanadium.browser/.MainActivity"))
    }

    @Test
    fun classifier_fuzzyFilter_ranksPrefixBeforeSubstring() {
        val apps = listOf(
            fakeApp("com.a.pod", "Podcast"),
            fakeApp("com.a.cal", "Calendar"),
            fakeApp("com.a.cam", "Camera"),
            fakeApp("com.a.msg", "Messages")
        )
        assertTrue(AppClassifier.fuzzyFilter(apps, "").isEmpty())
        val hits = AppClassifier.fuzzyFilter(apps, "ca")
        assertEquals(3, hits.size)
        assertEquals("Calendar", hits[0].label)
        assertEquals("Camera", hits[1].label)
        assertEquals("Podcast", hits[2].label)
    }

    @Test
    fun prefs_pinUnpinAndPruneMissingKeys() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = LauncherPrefs(ctx)
        prefs.setPinnedKeys(listOf("pkg.a/.A", "pkg.b/.B"))
        assertEquals(listOf("pkg.a/.A", "pkg.b/.B"), prefs.getPinnedKeys())

        assertTrue(prefs.togglePin("pkg.c/.C"))
        assertEquals(listOf("pkg.a/.A", "pkg.b/.B", "pkg.c/.C"), prefs.getPinnedKeys())

        assertFalse(prefs.togglePin("pkg.b/.B"))
        assertEquals(listOf("pkg.a/.A", "pkg.c/.C"), prefs.getPinnedKeys())

        prefs.setCategoryOverride("pkg.a/.A", LauncherCategory.MEDIA)
        assertEquals(LauncherCategory.MEDIA, prefs.getCategoryOverride("pkg.a/.A"))

        // Simulate pkg.c uninstalled mid-session -> prune must clean both pins & overrides
        prefs.setCategoryOverride("pkg.c/.C", LauncherCategory.SOCIAL)
        prefs.pruneMissingKeys(setOf("pkg.a/.A"))
        assertEquals(listOf("pkg.a/.A"), prefs.getPinnedKeys())
        assertNull(prefs.getCategoryOverride("pkg.c/.C"))
    }

    @Test
    fun repository_queryShortcutsSafely_returnsEmptyWhenNotDefaultHome() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = LauncherPrefs(ctx)
        val repo = AppRepository(ctx, prefs)
        val shortcuts = repo.queryShortcutsSafely("com.example.nonexistent")
        assertTrue("Must gracefully return empty list when not default Home", shortcuts.isEmpty())
    }
}
