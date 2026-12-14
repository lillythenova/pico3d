package com.example.launcher

import android.content.pm.ApplicationInfo
import java.util.Locale

/**
 * Deterministic app auto-categorizer, first-launch ★ Home favorite seeder,
 * A-Z index normalizer, and instant fuzzy search ranker.
 */
object AppClassifier {

    private val TALK_HINTS = arrayOf(
        "dialer", "phone", "telecom", "contacts", "messaging", "mms", "sms",
        "whatsapp", "telegram", "signal", "discord", "slack", "messenger",
        "mail", "gmail", "proton", "tutanota", "outlook", "chat", "element",
        "matrix", "teams", "zoom", "meet", "skype", "viber", "line", "wechat",
        "reddit", "twitter", "mastodon", "bluesky", "instagram", "snapchat", "threads"
    )

    private val MEDIA_HINTS = arrayOf(
        "camera", "gallery", "photos", "music", "spotify", "youtube", "vimeo",
        "netflix", "twitch", "plex", "jellyfin", "vlc", "mpv", "podcast",
        "audible", "soundcloud", "tidal", "deezer", "recorder", "audio",
        "video", "media", "cinema", "radio", "bandcamp", "newpipe", "grayjay",
        "snapseed", "lightroom", "canva"
    )

    private val PRIORITY_CORE_HINTS = arrayOf(
        arrayOf("dialer", "phone", "call"),
        arrayOf("messaging", "sms", "mms", "messages", "signal", "whatsapp"),
        arrayOf("camera"),
        arrayOf("vanadium", "chrome", "firefox", "brave", "browser", "mull", "cromite"),
        arrayOf("music", "spotify", "youtube", "newpipe", "vlc"),
        arrayOf("maps", "osmand", "organicmaps", "waze"),
        arrayOf("gallery", "photos", "aves"),
        arrayOf("notes", "keep", "obsidian", "standardnotes"),
        arrayOf("calendar", "etar"),
        arrayOf("settings")
    )

    fun classify(packageName: String, label: String, appCategory: Int): LauncherCategory {
        val pkg = packageName.lowercase(Locale.ROOT)
        val lbl = label.lowercase(Locale.ROOT)

        when (appCategory) {
            ApplicationInfo.CATEGORY_SOCIAL -> return LauncherCategory.TALK
            ApplicationInfo.CATEGORY_AUDIO,
            ApplicationInfo.CATEGORY_VIDEO,
            ApplicationInfo.CATEGORY_IMAGE -> return LauncherCategory.MEDIA
            ApplicationInfo.CATEGORY_GAME -> return LauncherCategory.PLAY
        }

        if (TALK_HINTS.any { pkg.contains(it) || lbl.contains(it) }) {
            return LauncherCategory.TALK
        }
        if (MEDIA_HINTS.any { pkg.contains(it) || lbl.contains(it) }) {
            return LauncherCategory.MEDIA
        }
        return LauncherCategory.PLAY
    }

    fun sortLetterFor(label: String): Char {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return '#'
        val ch = trimmed[0].uppercaseChar()
        return if (ch in 'A'..'Z') ch else '#'
    }

    fun seedDefaultFavorites(apps: List<LauncherApp>, maxCount: Int = 10): List<String> {
        if (apps.isEmpty() || maxCount <= 0) return emptyList()
        val chosen = LinkedHashSet<String>(maxCount)

        for (group in PRIORITY_CORE_HINTS) {
            if (chosen.size >= maxCount) break
            val match = apps.firstOrNull { app ->
                val pkg = app.packageName.lowercase(Locale.ROOT)
                val lbl = app.label.lowercase(Locale.ROOT)
                !chosen.contains(app.key) && group.any { hint -> pkg.contains(hint) || lbl.contains(hint) }
            }
            if (match != null) {
                chosen.add(match.key)
            }
        }

        for (app in apps) {
            if (chosen.size >= maxCount) break
            chosen.add(app.key)
        }
        return chosen.toList()
    }

    fun fuzzyFilter(apps: List<LauncherApp>, rawQuery: String): List<LauncherApp> {
        val q = rawQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()

        val prefixHits = ArrayList<LauncherApp>()
        val wordHits = ArrayList<LauncherApp>()
        val subHits = ArrayList<LauncherApp>()

        for (app in apps) {
            val lbl = app.label.lowercase(Locale.ROOT)
            if (lbl.startsWith(q)) {
                prefixHits.add(app)
            } else if (lbl.split(' ', '-', '_').any { it.startsWith(q) }) {
                wordHits.add(app)
            } else if (lbl.contains(q) || app.packageName.lowercase(Locale.ROOT).contains(q)) {
                subHits.add(app)
            }
        }

        prefixHits.sortBy { it.label.lowercase(Locale.ROOT) }
        wordHits.sortBy { it.label.lowercase(Locale.ROOT) }
        subHits.sortBy { it.label.lowercase(Locale.ROOT) }

        val merged = ArrayList<LauncherApp>(prefixHits.size + wordHits.size + subHits.size)
        merged.addAll(prefixHits)
        merged.addAll(wordHits)
        merged.addAll(subHits)
        return merged
    }
}
