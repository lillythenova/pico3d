package com.example.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.engine.VitaWaveTheme
import com.example.launcher.AppClassifier
import com.example.launcher.AppShortcutInfo
import com.example.launcher.LauncherApp
import com.example.launcher.LauncherCategory
import com.example.launcher.LauncherPrefs

enum class LauncherModal {
    NONE,
    SEARCH,
    SETTINGS,
    CATEGORY_PICKER,
    PICK_HOME_APPS,
    WAVE_COLOR_PICKER
}

private val VitaSapphireSurface = Color(0xEE0B1C42)
private val VitaSapphireCard = Color(0xFF132A5E)
private val VitaCyan = Color(0xFF7BE8FF)
private val VitaPillActive = Color(0xFFE3F7FF)
private val VitaNavyInk = Color(0xFF0A1D42)
private val VitaRimBorder = Color(0x5588D8FF)

@Composable
private fun AppLogoBubble(
    app: LauncherApp,
    loadIcon: (String) -> Bitmap?
) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = app.key) {
        value = withContext(Dispatchers.IO) {
            loadIcon(app.key)?.asImageBitmap()
        }
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(
                        Color(app.category.pillArgb).copy(alpha = 0.90f),
                        Color(0xFF0C2250)
                    )
                )
            )
            .border(1.dp, VitaCyan.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val img = bmp
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        } else {
            Text(
                text = app.sortLetter.toString(),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
fun SearchIslandOverlay(
    allApps: List<LauncherApp>,
    loadIcon: (String) -> Bitmap?,
    queryShortcuts: (String) -> List<AppShortcutInfo>,
    onLaunchApp: (LauncherApp) -> Unit,
    onLaunchShortcut: (AppShortcutInfo) -> Unit,
    onWebSearch: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val enterAnim = remember { Animatable(0f) }
    val density = LocalDensity.current.density

    LaunchedEffect(Unit) {
        enterAnim.animateTo(
            1f,
            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
        )
    }
    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (_: Throwable) {
        }
    }

    val trimmed = query.trim()
    val results = remember(trimmed, allApps) {
        if (trimmed.isEmpty()) {
            allApps.take(12)
        } else {
            AppClassifier.fuzzyFilter(allApps, trimmed).take(24)
        }
    }

    val topHit = results.firstOrNull()
    val topShortcuts = remember(topHit?.packageName, trimmed) {
        if (topHit != null && trimmed.isNotEmpty()) queryShortcuts(topHit.packageName) else emptyList()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99040B1F))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    val t = enterAnim.value
                    alpha = t.coerceIn(0f, 1f)
                    scaleX = 0.90f + 0.10f * t
                    scaleY = 0.90f + 0.10f * t
                    rotationX = (1f - t) * -14f
                    translationY = (1f - t) * -42f
                    cameraDistance = 14f * density
                }
                .clip(RoundedCornerShape(28.dp))
                .background(VitaSapphireSurface)
                .border(1.dp, VitaRimBorder, RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // M3E sculpted search capsule
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(VitaSapphireCard)
                    .border(1.2.dp, VitaCyan.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = PicoIcons.Search,
                    contentDescription = "Search",
                    tint = VitaCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search apps, URLs, or web...",
                            color = Color(0x99C4E4FF),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        cursorBrush = SolidColor(VitaCyan),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (topHit != null && trimmed.isNotEmpty()) {
                                    onLaunchApp(topHit)
                                } else if (trimmed.isNotEmpty()) {
                                    onWebSearch(trimmed)
                                }
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = PicoIcons.Settings,
                        contentDescription = "Launcher Settings",
                        tint = VitaCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Top-hit shortcuts row (when default Home grants permission)
            if (topShortcuts.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    topShortcuts.forEach { sc ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(VitaPillActive)
                                .clickable { onLaunchShortcut(sc) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = sc.shortLabel,
                                color = VitaNavyInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Fuzzy app match list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(290.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(results, key = { it.key }) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(VitaSapphireCard.copy(alpha = 0.72f))
                            .clickable { onLaunchApp(app) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            AppLogoBubble(app = app, loadIcon = loadIcon)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = app.label,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = app.category.label,
                            color = VitaCyan.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                if (trimmed.isNotEmpty()) {
                    item(key = "__web_search__") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(VitaPillActive)
                                .clickable { onWebSearch(trimmed) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = PicoIcons.Search,
                                contentDescription = null,
                                tint = VitaNavyInk,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Open \"$trimmed\" on web",
                                color = VitaNavyInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LauncherSettingsSheet(
    isDefaultHome: Boolean,
    wallpaperMode: Int,
    waveThemeMode: Int,
    showSparkles: Boolean,
    showHomeLabels: Boolean,
    tiltEnabled: Boolean,
    hapticsEnabled: Boolean,
    poolSoundsEnabled: Boolean,
    onSetDefaultHome: () -> Unit,
    onSelectWallpaperMode: (Int) -> Unit,
    onPickCustomPhoto: () -> Unit,
    onSelectWaveThemeMode: (Int) -> Unit,
    onToggleShowSparkles: (Boolean) -> Unit,
    onToggleShowLabels: (Boolean) -> Unit,
    onToggleTilt: (Boolean) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onTogglePoolSounds: (Boolean) -> Unit,
    onOpenPoolMode: () -> Unit,
    onOpenPhysicsChamber: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99040B1F))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .navigationBarsPadding()
            .statusBarsPadding()
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(30.dp))
                .background(VitaSapphireSurface)
                .border(1.2.dp, VitaRimBorder, RoundedCornerShape(30.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Vita3D Launcher",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "PlayStation Vita × Material 3 Expressive",
                        color = VitaCyan.copy(alpha = 0.85f),
                        fontSize = 12.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (isDefaultHome) Color(0xFF1F9A58) else VitaPillActive)
                        .clickable { onSetDefaultHome() }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = if (isDefaultHome) "Default Home ✓" else "Set Default Home",
                        color = if (isDefaultHome) Color.White else VitaNavyInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Quick-launch 3D experiences (Pool Table + preserved Physics Chamber)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF126B56))
                        .border(1.dp, VitaCyan.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                        .clickable { onOpenPoolMode() }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = PicoIcons.SportsEsports,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "3D Pool Table",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF2858C8))
                        .border(1.dp, VitaCyan.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                        .clickable { onOpenPhysicsChamber() }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = PicoIcons.Speed,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "3D Physics Box",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Wallpaper Source Selector (PS Vita Silk Wave / Phone System Wallpaper / Custom Photo)
            Text(
                text = "Wallpaper",
                color = VitaCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WallpaperOptionPill(
                    label = "PS Vita Wave",
                    selected = wallpaperMode == LauncherPrefs.WALLPAPER_VITA_WAVE,
                    onClick = { onSelectWallpaperMode(LauncherPrefs.WALLPAPER_VITA_WAVE) },
                    modifier = Modifier.weight(1f)
                )
                WallpaperOptionPill(
                    label = "Phone Wallpaper",
                    selected = wallpaperMode == LauncherPrefs.WALLPAPER_SYSTEM,
                    onClick = { onSelectWallpaperMode(LauncherPrefs.WALLPAPER_SYSTEM) },
                    modifier = Modifier.weight(1f)
                )
                WallpaperOptionPill(
                    label = "Pick Photo",
                    selected = wallpaperMode == LauncherPrefs.WALLPAPER_CUSTOM_PHOTO,
                    onClick = onPickCustomPhoto,
                    modifier = Modifier.weight(1f)
                )
            }

            // Wave Theme presets (shown when PS Vita Silk Wave is selected)
            if (wallpaperMode == LauncherPrefs.WALLPAPER_VITA_WAVE) {
                Text(
                    text = "Silk Wave Atmosphere",
                    color = VitaCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeChip(
                        label = "Auto (Category)",
                        dotColor = VitaCyan,
                        selected = waveThemeMode < 0,
                        onClick = { onSelectWaveThemeMode(-1) }
                    )
                    for (id in 0 until VitaWaveTheme.PRESETS.size) {
                        val preset = VitaWaveTheme.byId(id)
                        ThemeChip(
                            label = preset.name,
                            dotColor = Color(preset.waveEdgeR, preset.waveEdgeG, preset.waveEdgeB),
                            selected = waveThemeMode == id,
                            onClick = { onSelectWaveThemeMode(id) }
                        )
                    }
                }
            }

            SettingsToggleRow("Twinkling Bokeh Sparkles", showSparkles, onToggleShowSparkles)
            SettingsToggleRow("Home Orb Labels", showHomeLabels, onToggleShowLabels)
            SettingsToggleRow("Tilt & Inertia Sway", tiltEnabled, onToggleTilt)
            SettingsToggleRow("HD Tactile Haptics", hapticsEnabled, onToggleHaptics)
            SettingsToggleRow("3D Pool Sound Effects", poolSoundsEnabled, onTogglePoolSounds)
        }
    }
}

@Composable
private fun WallpaperOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) VitaPillActive else VitaSapphireCard)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) Color.White else VitaRimBorder,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) VitaNavyInk else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ThemeChip(
    label: String,
    dotColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) VitaPillActive else VitaSapphireCard)
            .border(
                width = 1.dp,
                color = if (selected) Color.White else VitaRimBorder,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            color = if (selected) VitaNavyInk else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(VitaSapphireCard.copy(alpha = 0.72f))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = VitaNavyInk,
                checkedTrackColor = VitaCyan,
                uncheckedThumbColor = Color(0xFFB4D0FF),
                uncheckedTrackColor = Color(0xFF0A1738)
            )
        )
    }
}

@Composable
fun CategoryPickerSheet(
    app: LauncherApp,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    onSelectCategory: (LauncherCategory) -> Unit,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99040B1F))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .navigationBarsPadding()
            .padding(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(28.dp))
                .background(VitaSapphireSurface)
                .border(1.2.dp, VitaRimBorder, RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = app.label,
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Pin to ★ Home button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isPinned) VitaPillActive else VitaSapphireCard)
                    .clickable { onTogglePin() }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = PicoIcons.Star,
                    contentDescription = null,
                    tint = if (isPinned) VitaNavyInk else VitaCyan,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (isPinned) "Pinned on ★ Home (tap to unpin)" else "Pin to ★ Home",
                    color = if (isPinned) VitaNavyInk else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "Move to Category",
                color = VitaCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    LauncherCategory.GAMES,
                    LauncherCategory.SOCIAL,
                    LauncherCategory.MEDIA,
                    LauncherCategory.TOOLS,
                    LauncherCategory.MISC
                ).forEach { cat ->
                    val selected = app.category == cat
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) VitaPillActive else Color(cat.pillArgb))
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) Color.White else VitaRimBorder,
                                shape = RoundedCornerShape(18.dp)
                            )
                            .clickable { onSelectCategory(cat) }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = cat.label,
                            color = if (selected) VitaNavyInk else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(VitaSapphireCard)
                        .clickable { onAppInfo() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(PicoIcons.Info, null, tint = VitaCyan, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("App Info", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                if (!app.isSystemApp) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF5A1A28))
                            .clickable { onUninstall() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(PicoIcons.Delete, null, tint = Color(0xFFFFB0BC), modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Uninstall", color = Color(0xFFFFD8DE), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun HomeAppsPickerOverlay(
    allApps: List<LauncherApp>,
    pinnedKeys: Set<String>,
    loadIcon: (String) -> Bitmap?,
    onTogglePin: (String) -> Unit,
    onDone: () -> Unit
) {
    var filter by remember { mutableStateOf("") }
    val enterAnim = remember { Animatable(0f) }
    val density = LocalDensity.current.density
    LaunchedEffect(Unit) {
        enterAnim.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
    }
    val shown = remember(filter, allApps) {
        val q = filter.trim()
        if (q.isEmpty()) allApps else AppClassifier.fuzzyFilter(allApps, q)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99040B1F))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDone
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .graphicsLayer {
                    val t = enterAnim.value
                    alpha = t.coerceIn(0f, 1f)
                    scaleX = 0.90f + 0.10f * t
                    scaleY = 0.90f + 0.10f * t
                    rotationX = (1f - t) * 14f
                    translationY = (1f - t) * 48f
                    cameraDistance = 14f * density
                }
                .clip(RoundedCornerShape(28.dp))
                .background(VitaSapphireSurface)
                .border(1.2.dp, VitaRimBorder, RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Home Apps",
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${pinnedKeys.size} selected for startup Home",
                        color = VitaCyan.copy(alpha = 0.85f),
                        fontSize = 12.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(VitaPillActive)
                        .clickable(onClick = onDone)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("Done", color = VitaNavyInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(VitaSapphireCard)
                    .border(1.dp, VitaRimBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(PicoIcons.Search, null, tint = VitaCyan, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (filter.isEmpty()) {
                        Text("Filter apps...", color = Color(0x88C4E4FF), fontSize = 14.sp)
                    }
                    BasicTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        cursorBrush = SolidColor(VitaCyan),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(shown, key = { it.key }) { app ->
                    val pinned = pinnedKeys.contains(app.key)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (pinned) VitaPillActive else VitaSapphireCard.copy(alpha = 0.72f))
                            .clickable { onTogglePin(app.key) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            AppLogoBubble(app = app, loadIcon = loadIcon)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = app.label,
                                color = if (pinned) VitaNavyInk else Color.White,
                                fontSize = 14.sp,
                                fontWeight = if (pinned) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = if (pinned) "On Home" else app.category.label,
                            color = if (pinned) VitaNavyInk.copy(alpha = 0.75f) else VitaCyan.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WaveColorPickerOverlay(
    initialArgb: Int,
    waveThemeMode: Int,
    onColorChanged: (Int) -> Unit,
    onSelectAuto: () -> Unit,
    onSelectPreset: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val initHsv = remember(initialArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialArgb, it) }
    }
    var hue by remember { mutableFloatStateOf(initHsv[0]) }
    var sat by remember { mutableFloatStateOf(initHsv[1].coerceIn(0.05f, 1f)) }
    var value by remember { mutableFloatStateOf(initHsv[2].coerceIn(0.22f, 1f)) }
    val enterAnim = remember { Animatable(0f) }
    val density = LocalDensity.current.density

    LaunchedEffect(Unit) {
        enterAnim.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
    }

    val currentArgb = remember(hue, sat, value) {
        AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
    }
    val hexText = remember(currentArgb) {
        String.format("#%06X", 0xFFFFFF and currentArgb)
    }

    fun emitColor(h: Float, s: Float, v: Float) {
        hue = h.coerceIn(0f, 360f)
        sat = s.coerceIn(0f, 1f)
        value = v.coerceIn(0.18f, 1f)
        onColorChanged(AndroidColor.HSVToColor(floatArrayOf(hue, sat, value)))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Very light scrim so the real live PS Vita Silk Wave stays vivid above the picker!
            .background(Color(0x28040B1F))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .navigationBarsPadding()
            .statusBarsPadding()
            .padding(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    val t = enterAnim.value
                    alpha = t.coerceIn(0f, 1f)
                    scaleX = 0.92f + 0.08f * t
                    scaleY = 0.92f + 0.08f * t
                    rotationX = (1f - t) * 14f
                    translationY = (1f - t) * 56f
                    cameraDistance = 14f * density
                }
                .clip(RoundedCornerShape(28.dp))
                .background(VitaSapphireSurface)
                .border(1.2.dp, VitaRimBorder, RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header: Live color preview jewel + Hex + Done
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(currentArgb))
                            .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                    )
                    Column {
                        Text(
                            text = "Wave Color",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (waveThemeMode == LauncherPrefs.WAVE_THEME_AUTO) "Auto per category" else hexText,
                            color = VitaCyan.copy(alpha = 0.88f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (waveThemeMode == LauncherPrefs.WAVE_THEME_AUTO) VitaPillActive else VitaSapphireCard
                            )
                            .border(1.dp, VitaRimBorder, RoundedCornerShape(18.dp))
                            .clickable(onClick = onSelectAuto)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Auto",
                            color = if (waveThemeMode == LauncherPrefs.WAVE_THEME_AUTO) VitaNavyInk else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(VitaPillActive)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text("Done", color = VitaNavyInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Full-Spectrum 2D Hue (X) × Saturation (Y) Pad — live previews PS Vita Silk Wave in real time!
            val rainbowColors = remember {
                listOf(
                    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                    Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.2.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ny = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitColor(nx * 360f, 1f - ny, value)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ny = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitColor(nx * 360f, 1f - ny, value)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(brush = Brush.horizontalGradient(rainbowColors))
                    drawRect(
                        brush = Brush.verticalGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.92f))
                        )
                    )
                    // Subtle richness darkening reflecting the Brightness slider
                    val dimAlpha = (1f - value).coerceIn(0f, 0.72f)
                    if (dimAlpha > 0.01f) {
                        drawRect(Color.Black.copy(alpha = dimAlpha))
                    }
                    val cx = (hue / 360f).coerceIn(0f, 1f) * size.width
                    val cy = (1f - sat).coerceIn(0f, 1f) * size.height
                    drawCircle(color = Color.Black.copy(alpha = 0.55f), radius = 14.dp.toPx(), center = Offset(cx, cy))
                    drawCircle(color = Color(currentArgb), radius = 10.dp.toPx(), center = Offset(cx, cy))
                    drawCircle(
                        color = Color.White,
                        radius = 12.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.6.dp.toPx())
                    )
                }
            }

            // Brightness / Depth Slider
            val pureHueColor = remember(hue, sat) {
                Color(AndroidColor.HSVToColor(floatArrayOf(hue, sat, 1f)))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.32f), RoundedCornerShape(17.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            val t = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitColor(hue, sat, 0.18f + t * 0.82f)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val t = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitColor(hue, sat, 0.18f + t * 0.82f)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(Color(0xFF141824), pureHueColor)),
                        cornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                    )
                    val t = ((value - 0.18f) / 0.82f).coerceIn(0f, 1f)
                    val kx = (14.dp.toPx() + t * (size.width - 28.dp.toPx())).coerceIn(14.dp.toPx(), size.width - 14.dp.toPx())
                    val ky = size.height * 0.5f
                    drawCircle(color = Color(currentArgb), radius = 11.dp.toPx(), center = Offset(kx, ky))
                    drawCircle(
                        color = Color.White,
                        radius = 12.dp.toPx(),
                        center = Offset(kx, ky),
                        style = Stroke(width = 2.4.dp.toPx())
                    )
                }
            }

            // Quick Classic PS Vita Swatches row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (id in 0 until VitaWaveTheme.PRESETS.size) {
                    val preset = VitaWaveTheme.byId(id)
                    val isSelected = waveThemeMode == id
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 34.dp else 28.dp)
                            .clip(CircleShape)
                            .background(Color(preset.swatchArgb))
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) Color.White else Color.White.copy(alpha = 0.45f),
                                shape = CircleShape
                            )
                            .clickable {
                                val hsv = FloatArray(3)
                                AndroidColor.colorToHSV(preset.swatchArgb, hsv)
                                hue = hsv[0]
                                sat = hsv[1].coerceIn(0.05f, 1f)
                                value = hsv[2].coerceIn(0.22f, 1f)
                                onSelectPreset(id)
                            }
                    )
                }
            }
        }
    }
}
