package com.example.launcher

/**
 * Five looping PlayStation Vita × Material 3 Expressive launcher categories.
 * Each category carries its paired PS3/PS Vita silk wave preset and sculpted M3E pill color.
 */
enum class LauncherCategory(
    val index: Int,
    val label: String,
    val waveThemeId: Int,
    val pillArgb: Int
) {
    HOME(0, "Home", 1, 0xFFE3F7FF.toInt()),
    ALL(1, "All", 0, 0xFF2858C8.toInt()),
    TALK(2, "Talk", 2, 0xFF3E4BC8.toInt()),
    MEDIA(3, "Media", 6, 0xFF7B3EC8.toInt()),
    PLAY(4, "Play", 3, 0xFF1F9A58.toInt());

    companion object {
        const val COUNT = 5

        fun byIndex(idx: Int): LauncherCategory {
            val wrapped = ((idx % COUNT) + COUNT) % COUNT
            return entries[wrapped]
        }

        fun byNameOrNull(name: String?): LauncherCategory? {
            if (name.isNullOrEmpty()) return null
            return entries.firstOrNull { it.name == name }
        }
    }
}
