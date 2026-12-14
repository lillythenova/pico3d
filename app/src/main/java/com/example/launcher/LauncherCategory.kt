package com.example.launcher

/**
 * Six Play-Store-aligned launcher categories:
 * - HOME: User's favorited Home apps (clean/empty on startup; hold any app to favorite)
 * - GAMES: Play Store Games & game streaming/emulators (ApplicationInfo.CATEGORY_GAME)
 * - SOCIAL: Social networks, messaging, email, phone & contacts (CATEGORY_SOCIAL)
 * - MEDIA: Music, audio, video, streaming, camera & gallery (CATEGORY_AUDIO/VIDEO/IMAGE)
 * - TOOLS: Productivity, browsers, maps, settings, notes & dev tools (CATEGORY_PRODUCTIVITY/MAPS)
 * - MISC: Shopping, shipping, banking, food, travel, health, news & everything else
 */
enum class LauncherCategory(
    val index: Int,
    val label: String,
    val waveThemeId: Int,
    val pillArgb: Int
) {
    HOME(0, "Home", 1, 0xFF1F70E0.toInt()),
    GAMES(1, "Games", 3, 0xFF1F9A58.toInt()),
    SOCIAL(2, "Social", 2, 0xFF3E4BC8.toInt()),
    MEDIA(3, "Media", 6, 0xFF7B3EC8.toInt()),
    TOOLS(4, "Tools", 0, 0xFF2268B8.toInt()),
    MISC(5, "Misc", 4, 0xFF5A6578.toInt());

    companion object {
        const val COUNT = 6

        fun byIndex(idx: Int): LauncherCategory {
            val wrapped = ((idx % COUNT) + COUNT) % COUNT
            return entries[wrapped]
        }

        fun byNameOrNull(name: String?): LauncherCategory? {
            if (name.isNullOrEmpty()) return null
            return when (name) {
                "TALK" -> SOCIAL
                "PLAY" -> GAMES
                "ALL" -> MISC
                else -> entries.firstOrNull { it.name == name }
            }
        }
    }
}
