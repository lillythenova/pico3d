package com.example.launcher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Asynchronous Android LauncherApps repository with native Android 15/16 Private Space support:
 * - Queries all launchable apps off the main thread and reacts live to package installs/removals.
 * - Discovers Android 15+ Private Space profile (USER_TYPE_PROFILE_PRIVATE) when default Home,
 *   keeps Private Space apps strictly isolated from Home/Categories, and handles lock/unlock broadcasts.
 * - Safely queries dynamic/manifest app shortcuts (gracefully returns empty before default Home).
 * - Exposes icon Drawable loading, profile-aware app/shortcut launches, App Info, Uninstall, and Default Home check.
 */
class AppRepository(
    context: Context,
    private val prefs: LauncherPrefs
) {
    data class PrivateSpaceState(
        val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM,
        val exists: Boolean = false,
        val isLocked: Boolean = true,
        val apps: List<LauncherApp> = emptyList()
    )

    private val appContext: Context = context.applicationContext
    private val launcherApps: LauncherApps? =
        appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
    private val userManager: UserManager? =
        appContext.getSystemService(Context.USER_SERVICE) as? UserManager
    private val userHandle: UserHandle = Process.myUserHandle()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Vita3D-AppLoader").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
        }
    }

    private val activityCache = ConcurrentHashMap<String, LauncherActivityInfo>()
    private val privateActivityCache = ConcurrentHashMap<String, LauncherActivityInfo>()
    private val shortcutCache = ConcurrentHashMap<String, List<ShortcutInfo>>()

    @Volatile
    var allApps: List<LauncherApp> = emptyList()
        private set

    @Volatile
    var pinnedApps: List<LauncherApp> = emptyList()
        private set

    @Volatile
    var privateProfileUser: UserHandle? = null
        private set

    @Volatile
    var privateSpaceState: PrivateSpaceState = PrivateSpaceState()
        private set

    private var onUpdatedListener: ((all: List<LauncherApp>, pinned: List<LauncherApp>) -> Unit)? = null
    private var onPrivateSpaceListener: ((PrivateSpaceState) -> Unit)? = null
    private var callbackRegistered = false
    private var profileReceiverRegistered = false

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) {
            if (packageName != null) shortcutCache.remove(packageName)
            if (user != null && user == privateProfileUser) refreshPrivateSpaceAsync() else reloadAsync()
        }

        override fun onPackageAdded(packageName: String?, user: UserHandle?) {
            if (user != null && user == privateProfileUser) refreshPrivateSpaceAsync() else reloadAsync()
        }

        override fun onPackageChanged(packageName: String?, user: UserHandle?) {
            if (packageName != null) shortcutCache.remove(packageName)
            if (user != null && user == privateProfileUser) refreshPrivateSpaceAsync() else reloadAsync()
        }

        override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) {
            if (user != null && user == privateProfileUser) refreshPrivateSpaceAsync() else reloadAsync()
        }

        override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) {
            if (user != null && user == privateProfileUser) refreshPrivateSpaceAsync() else reloadAsync()
        }

        override fun onShortcutsChanged(
            packageName: String,
            shortcuts: MutableList<ShortcutInfo>,
            user: UserHandle
        ) {
            if (user == userHandle) {
                shortcutCache[packageName] = shortcuts.toList()
            }
        }
    }

    private val profileReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshPrivateSpaceAsync()
        }
    }

    fun setOnPrivateSpaceListener(listener: (PrivateSpaceState) -> Unit) {
        this.onPrivateSpaceListener = listener
        listener(privateSpaceState)
    }

    fun registerCallbacks() {
        if (!callbackRegistered && launcherApps != null) {
            try {
                launcherApps.registerCallback(packageCallback)
                callbackRegistered = true
            } catch (_: Throwable) {
            }
        }
        if (!profileReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    addAction(Intent.ACTION_PROFILE_AVAILABLE)
                    addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                    addAction(Intent.ACTION_PROFILE_ADDED)
                    addAction(Intent.ACTION_PROFILE_REMOVED)
                }
            }
            try {
                ContextCompat.registerReceiver(
                    appContext,
                    profileReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                profileReceiverRegistered = true
            } catch (_: Throwable) {
            }
        }
    }

    fun unregisterCallbacks() {
        if (callbackRegistered && launcherApps != null) {
            try {
                launcherApps.unregisterCallback(packageCallback)
            } catch (_: Throwable) {
            }
            callbackRegistered = false
        }
        if (profileReceiverRegistered) {
            try {
                appContext.unregisterReceiver(profileReceiver)
            } catch (_: Throwable) {
            }
            profileReceiverRegistered = false
        }
    }

    fun loadAsync(onUpdated: (all: List<LauncherApp>, pinned: List<LauncherApp>) -> Unit) {
        this.onUpdatedListener = onUpdated
        reloadAsync()
    }

    fun reloadAsync() {
        executor.execute {
            val loaded = loadAllSync()
            allApps = loaded.first
            pinnedApps = loaded.second
            onUpdatedListener?.invoke(loaded.first, loaded.second)
            val ps = loadPrivateSpaceSync()
            privateSpaceState = ps
            onPrivateSpaceListener?.invoke(ps)
        }
    }

    fun refreshPrivateSpaceAsync() {
        executor.execute {
            val ps = loadPrivateSpaceSync()
            privateSpaceState = ps
            onPrivateSpaceListener?.invoke(ps)
        }
    }

    fun loadAllSync(): Pair<List<LauncherApp>, List<LauncherApp>> {
        val la = launcherApps ?: return Pair(emptyList(), emptyList())
        val selfPkg = appContext.packageName
        val infos = try {
            la.getActivityList(null, userHandle)
        } catch (_: Throwable) {
            emptyList()
        }

        val apps = ArrayList<LauncherApp>(infos.size)
        val validKeys = HashSet<String>(infos.size * 2)

        for (info in infos) {
            val cn = info.componentName
            if (cn.packageName == selfPkg) continue
            val key = "${cn.packageName}/${cn.className}"
            activityCache[key] = info
            validKeys.add(key)

            val label = info.label?.toString()?.trim().orEmpty().ifEmpty { cn.packageName }
            val appInfo = info.applicationInfo
            val appCat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appInfo.category
            } else {
                ApplicationInfo.CATEGORY_UNDEFINED
            }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val overrideCat = prefs.getCategoryOverride(key)
            val category = overrideCat ?: AppClassifier.classify(cn.packageName, label, appCat)

            apps.add(
                LauncherApp(
                    key = key,
                    packageName = cn.packageName,
                    activityName = cn.className,
                    label = label,
                    sortLetter = AppClassifier.sortLetterFor(label),
                    category = category,
                    isSystemApp = isSystem,
                    shortcuts = emptyList(),
                    userHandle = userHandle,
                    isPrivateSpace = false
                )
            )
        }

        apps.sortBy { it.label.lowercase(Locale.ROOT) }
        activityCache.keys.retainAll(validKeys)
        if (validKeys.isNotEmpty()) {
            prefs.pruneMissingKeys(validKeys)
        }

        // Home starts clean & empty by default; only apps the user explicitly favorites appear on Home!
        prefs.ensureCleanDefaultHomeV2()
        val pinnedKeys = prefs.getPinnedKeys()

        val byKey = HashMap<String, LauncherApp>(apps.size * 2)
        for (a in apps) byKey[a.key] = a
        val pinned = ArrayList<LauncherApp>(pinnedKeys.size)
        for (pk in pinnedKeys) {
            val app = byKey[pk]
            if (app != null) pinned.add(app)
        }
        return Pair(apps, pinned)
    }

    private fun findPrivateProfileUser(): UserHandle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
        val la = launcherApps ?: return null
        return try {
            for (profile in la.profiles) {
                if (profile == userHandle) continue
                val info = la.getLauncherUserInfo(profile)
                if (info != null && info.userType == UserManager.USER_TYPE_PROFILE_PRIVATE) {
                    return profile
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun loadPrivateSpaceSync(): PrivateSpaceState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            privateProfileUser = null
            privateActivityCache.clear()
            return PrivateSpaceState(supported = false, exists = false, isLocked = true, apps = emptyList())
        }
        val la = launcherApps
        val privUser = findPrivateProfileUser()
        privateProfileUser = privUser
        if (la == null || privUser == null) {
            privateActivityCache.clear()
            return PrivateSpaceState(supported = true, exists = false, isLocked = true, apps = emptyList())
        }
        val locked = try {
            userManager?.isQuietModeEnabled(privUser) ?: true
        } catch (_: Throwable) {
            true
        }
        if (locked) {
            privateActivityCache.clear()
            return PrivateSpaceState(supported = true, exists = true, isLocked = true, apps = emptyList())
        }

        val infos = try {
            la.getActivityList(null, privUser)
        } catch (_: Throwable) {
            emptyList()
        }
        val selfPkg = appContext.packageName
        val privApps = ArrayList<LauncherApp>(infos.size)
        val validKeys = HashSet<String>(infos.size * 2)
        for (info in infos) {
            val cn = info.componentName
            if (cn.packageName == selfPkg) continue
            val key = "private:${cn.packageName}/${cn.className}"
            privateActivityCache[key] = info
            validKeys.add(key)

            val label = info.label?.toString()?.trim().orEmpty().ifEmpty { cn.packageName }
            val appInfo = info.applicationInfo
            val appCat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appInfo.category
            } else {
                ApplicationInfo.CATEGORY_UNDEFINED
            }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val category = AppClassifier.classify(cn.packageName, label, appCat)

            privApps.add(
                LauncherApp(
                    key = key,
                    packageName = cn.packageName,
                    activityName = cn.className,
                    label = label,
                    sortLetter = AppClassifier.sortLetterFor(label),
                    category = category,
                    isSystemApp = isSystem,
                    shortcuts = emptyList(),
                    userHandle = privUser,
                    isPrivateSpace = true
                )
            )
        }
        privApps.sortBy { it.label.lowercase(Locale.ROOT) }
        privateActivityCache.keys.retainAll(validKeys)
        return PrivateSpaceState(supported = true, exists = true, isLocked = false, apps = privApps)
    }

    /** Triggers Android's native biometric/PIN unlock dialog for Private Space. */
    fun unlockPrivateSpace(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val privUser = privateProfileUser ?: findPrivateProfileUser() ?: return false
        return try {
            userManager?.requestQuietModeEnabled(false, privUser) ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /** Instantly locks Private Space and stops all private apps. */
    fun lockPrivateSpace(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val privUser = privateProfileUser ?: findPrivateProfileUser() ?: return false
        val ok = try {
            userManager?.requestQuietModeEnabled(true, privUser) ?: false
        } catch (_: Throwable) {
            false
        }
        refreshPrivateSpaceAsync()
        return ok
    }

    /** Opens Android's native Private Space settings page (or Privacy/Security settings fallback). */
    fun openPrivateSpaceSettings(activity: Activity? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val sender: IntentSender? = try {
                launcherApps?.privateSpaceSettingsIntent
            } catch (_: Throwable) {
                null
            }
            if (sender != null) {
                try {
                    if (activity != null) {
                        activity.startIntentSender(sender, null, 0, 0, 0)
                    } else {
                        appContext.startIntentSender(sender, null, Intent.FLAG_ACTIVITY_NEW_TASK, Intent.FLAG_ACTIVITY_NEW_TASK, 0)
                    }
                    return
                } catch (_: Throwable) {
                }
            }
        }
        for (action in listOf(Settings.ACTION_PRIVACY_SETTINGS, Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                appContext.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Throwable) {
            }
        }
    }

    fun loadAppIconDrawable(key: String): Drawable? {
        val isPrivate = privateActivityCache.containsKey(key)
        val info = activityCache[key] ?: privateActivityCache[key] ?: return null
        val dpi = appContext.resources.displayMetrics.densityDpi
        return try {
            if (isPrivate) info.getBadgedIcon(dpi) else info.getIcon(dpi)
        } catch (_: Throwable) {
            try {
                info.getIcon(0)
            } catch (_: Throwable) {
                try {
                    appContext.packageManager.getApplicationIcon(info.componentName.packageName)
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }

    fun loadAppIconBitmap(key: String, sizePx: Int = 96): Bitmap? {
        val drawable = loadAppIconDrawable(key) ?: return null
        return try {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Safely queries dynamic & manifest shortcuts for a package (max 4).
     * Android throws SecurityException before Vita3D is set as the default Home app -> returns empty.
     */
    fun queryShortcutsSafely(packageName: String): List<AppShortcutInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return emptyList()
        val la = launcherApps ?: return emptyList()
        val cached = shortcutCache[packageName]
        val raw = if (cached != null) {
            cached
        } else {
            try {
                if (!la.hasShortcutHostPermission()) return emptyList()
                val query = LauncherApps.ShortcutQuery()
                    .setPackage(packageName)
                    .setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                    )
                val list = la.getShortcuts(query, userHandle).orEmpty()
                shortcutCache[packageName] = list
                list
            } catch (_: SecurityException) {
                emptyList()
            } catch (_: IllegalStateException) {
                emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        return raw.take(4).map { sc ->
            AppShortcutInfo(
                id = sc.id,
                packageName = sc.`package`,
                shortLabel = (sc.shortLabel ?: sc.longLabel ?: sc.id).toString()
            )
        }
    }

    fun launchApp(app: LauncherApp): Boolean {
        val la = launcherApps
        val cn = ComponentName(app.packageName, app.activityName)
        val targetUser = app.userHandle ?: userHandle
        if (la != null) {
            try {
                la.startMainActivity(cn, targetUser, null, null)
                return true
            } catch (_: Throwable) {
            }
        }
        if (app.isPrivateSpace) return false
        return try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = cn
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            appContext.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun launchShortcut(shortcut: AppShortcutInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return false
        val la = launcherApps ?: return false
        return try {
            la.startShortcut(shortcut.packageName, shortcut.id, null, null, userHandle)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openAppInfo(app: LauncherApp) {
        val la = launcherApps
        val targetUser = app.userHandle ?: userHandle
        if (la != null) {
            try {
                la.startAppDetailsActivity(ComponentName(app.packageName, app.activityName), targetUser, null, null)
                return
            } catch (_: Throwable) {
            }
        }
        openAppInfo(app.packageName)
    }

    fun openAppInfo(packageName: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    fun requestUninstall(app: LauncherApp) {
        try {
            val intent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.fromParts("package", app.packageName, null)
                if (app.userHandle != null && app.isPrivateSpace) {
                    putExtra(Intent.EXTRA_USER, app.userHandle)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    fun requestUninstall(packageName: String) {
        try {
            val intent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    fun isDefaultHome(): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = appContext.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            resolved?.activityInfo?.packageName == appContext.packageName
        } catch (_: Throwable) {
            false
        }
    }

    fun openDefaultHomeSettings() {
        try {
            val intent = Intent(Settings.ACTION_HOME_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Throwable) {
            try {
                appContext.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
            }
        }
    }

    fun openWebOrUrl(rawQuery: String) {
        val q = rawQuery.trim()
        if (q.isEmpty()) return
        val isUrl = q.startsWith("http://") || q.startsWith("https://") ||
            (!q.contains(' ') && q.contains('.') && q.length >= 4)
        try {
            val intent = if (isUrl) {
                val url = if (q.startsWith("http://") || q.startsWith("https://")) q else "https://$q"
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            } else {
                Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", q)
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }
}
