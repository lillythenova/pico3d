package com.example.launcher

import android.content.pm.ApplicationInfo
import java.util.Locale

/**
 * Smart token-aware app categorizer, first-launch ★ Home favorite seeder,
 * A-Z index normalizer, and instant fuzzy search ranker.
 */
object AppClassifier {

    // Play-Store-aligned fallback hints (only consulted when Android ApplicationInfo.category is CATEGORY_UNDEFINED!)
    private val GAME_HINTS = arrayOf(
        "game", "games", "xbox", "xstreaming", "playstation", "steam", "roblox", "minecraft",
        "clonedrone", "supercell", "clash", "brawl", "genshin", "honkai", "fortnite", "pubg",
        "retroarch", "dolphin", "ppsspp", "citra", "yuzu", "vita3k", "drastic", "lemuroid", "itch"
    )

    private val SOCIAL_HINTS = arrayOf(
        "dialer", "phone", "telecom", "contacts", "messaging", "messages", "mms", "sms",
        "whatsapp", "telegram", "signal", "discord", "slack", "messenger", "fluxer",
        "gmail", "protonmail", "tutanota", "outlook", "infomaniak", "thunderbird", "k9", "fairmail",
        "element", "matrix", "teams", "zoom", "skype", "viber", "wechat",
        "reddit", "twitter", "mastodon", "bluesky", "instagram", "snapchat", "threads", "facebook"
    )

    private val MEDIA_HINTS = arrayOf(
        "camera", "gallery", "photos", "music", "simpmusic", "metrolist", "spotify", "youtube", "tizentube",
        "tiktok", "ytdlnis", "vimeo", "netflix", "twitch", "plex", "jellyfin", "vlc", "mpv",
        "podcast", "audible", "soundcloud", "tidal", "deezer", "recorder", "audio",
        "video", "media", "cinema", "radio", "bandcamp", "newpipe", "grayjay", "snapseed", "lightroom",
        "canva", "ibispaint", "framed", "mereframe"
    )

    // Explicit browser, system settings, launcher & AI assistant tokens that Play Store sometimes flags as SOCIAL
    private val TOOL_OVERRIDE_HINTS = arrayOf(
        "browser", "brave", "vanadium", "chrome", "firefox", "cromite", "mull", "opera", "edge",
        "settings", "launcher", "chatgpt", "openai", "claude", "gemini", "perplexity"
    )

    private val TOOLS_HINTS = arrayOf(
        "chatgpt", "openai", "claude", "gemini", "perplexity",
        "browser", "brave", "vanadium", "chrome", "firefox", "cromite", "mull", "opera", "edge",
        "settings", "launcher", "tailscale", "kdeconnect", "calculator", "clock", "calendar",
        "files", "zarchiver", "amaze", "terminal", "termux", "github", "obsidian", "keep", "notes",
        "authenticator", "auditor", "bitwarden", "keepass", "vpn", "wireguard", "maps", "osmand",
        "waze", "kdrive", "drive", "docs", "sheets", "translate", "weather", "compass"
    )

    private val PRIORITY_CORE_HINTS = arrayOf(
        arrayOf("dialer", "phone", "call"),
        arrayOf("messaging", "sms", "mms", "messages", "signal", "whatsapp"),
        arrayOf("camera"),
        arrayOf("vanadium", "chrome", "firefox", "brave", "browser", "mull", "cromite"),
        arrayOf("simpmusic", "music", "spotify", "youtube", "newpipe", "vlc"),
        arrayOf("discord", "telegram"),
        arrayOf("gallery", "photos", "aves"),
        arrayOf("maps", "osmand", "organicmaps", "waze"),
        arrayOf("notes", "keep", "obsidian", "standardnotes"),
        arrayOf("settings")
    )

    private fun matchesToken(pkg: String, lbl: String, hints: Array<String>): Boolean {
        val tokens = (pkg + " " + lbl).split('.', '_', '-', ' ', '/')
        for (h in hints) {
            if (tokens.any { it == h || (h.length >= 5 && it.contains(h)) }) {
                return true
            }
        }
        return false
    }

    /**
     * Categorizes apps using their real Google Play Store / Android ApplicationInfo.category FIRST,
     * falling back to clean Play-Store-aligned heuristics when UNDEFINED, and routing shopping,
     * shipping, finance, food, travel & uncategorized apps cleanly into MISC!
     */
    fun classify(packageName: String, label: String, appCategory: Int): LauncherCategory {
        val pkg = packageName.lowercase(Locale.ROOT)
        val lbl = label.lowercase(Locale.ROOT)

        // 0. Explicit browser / system settings / launcher / AI tool override (prevents Brave/Settings landing in Social)
        if (matchesToken(pkg, lbl, TOOL_OVERRIDE_HINTS)) return LauncherCategory.TOOLS

        // 1. Trust official Google Play / Android ApplicationInfo.category first!
        when (appCategory) {
            ApplicationInfo.CATEGORY_GAME -> return LauncherCategory.GAMES
            ApplicationInfo.CATEGORY_AUDIO,
            ApplicationInfo.CATEGORY_VIDEO,
            ApplicationInfo.CATEGORY_IMAGE -> return LauncherCategory.MEDIA
            ApplicationInfo.CATEGORY_SOCIAL -> return LauncherCategory.SOCIAL
            ApplicationInfo.CATEGORY_PRODUCTIVITY,
            ApplicationInfo.CATEGORY_MAPS -> return LauncherCategory.TOOLS
            ApplicationInfo.CATEGORY_NEWS -> return LauncherCategory.MISC
        }

        // 2. Fallback for CATEGORY_UNDEFINED apps (sideloaded / F-Droid / AOSP system apps)
        if (matchesToken(pkg, lbl, GAME_HINTS)) return LauncherCategory.GAMES
        if (matchesToken(pkg, lbl, MEDIA_HINTS)) return LauncherCategory.MEDIA
        if (matchesToken(pkg, lbl, SOCIAL_HINTS)) return LauncherCategory.SOCIAL
        if (pkg.contains("mail") || lbl.contains("mail")) return LauncherCategory.SOCIAL
        if (matchesToken(pkg, lbl, TOOLS_HINTS)) return LauncherCategory.TOOLS

        // 3. Everything else (shopping, shipping, banking, food, health, lifestyle, misc) -> Misc!
        return LauncherCategory.MISC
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
                !chosen.contains(app.key) && matchesToken(pkg, lbl, group)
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
