package com.example.launcher

/**
 * Five smart looping PlayStation Vita × Material 3 Expressive launcher sections:
 * - HOME: User's hand-picked Home apps (boots straight here on startup!)
 * - SOCIAL: Messaging, calls, email, contacts, social networks
 * - MEDIA: Video, music, camera, gallery, podcasts
 * - GAMES: Games, game streaming, consoles, emulators
 * - TOOLS: Browsers, AI, system settings, productivity, smart-home & utilities
 */
enum class LauncherCategory(
    val index: Int,
    val label: String,
    val waveThemeId: Int,
    val pillArgb: Int
) {
    HOME(0, "Home", 1, 0xFF1F70E0.toInt()),
    SOCIAL(1, "Social", 2, 0xFF3E4BC8.toInt()),
    MEDIA(2, "Media", 6, 0xFF7B3EC8.toInt()),
    GAMES(3, "Games", 3, 0xFF1F9A58.toInt()),
    TOOLS(4, "Tools", 0, 0xFF2268B8.toInt());

    companion object {
        const val COUNT = 5

        fun byIndex(idx: Int): LauncherCategory {
            val wrapped = ((idx % COUNT) + COUNT) % COUNT
            return entries[wrapped]
        }

        fun byNameOrNull(name: String?): LauncherCategory? {
            if (name.isNullOrEmpty()) return null
            // Backwards-compatible mapping for previously saved overrides
            return when (name) {
                "TALK" -> SOCIAL
                "PLAY" -> GAMES
                "ALL" -> TOOLS
                else -> entries.firstOrNull { it.name == name }
            }
        }
    }
}
