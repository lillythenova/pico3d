package com.example.launcher

data class AppShortcutInfo(
    val id: String,
    val packageName: String,
    val shortLabel: String
)

data class LauncherApp(
    val key: String,
    val packageName: String,
    val activityName: String,
    val label: String,
    val sortLetter: Char,
    val category: LauncherCategory,
    val isSystemApp: Boolean,
    val shortcuts: List<AppShortcutInfo> = emptyList()
)
