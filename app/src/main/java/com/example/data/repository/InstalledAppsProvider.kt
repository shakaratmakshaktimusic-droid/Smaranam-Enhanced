package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import com.example.blocker.BrowserUrlExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isAlwaysExempt: Boolean
)

/**
 * Discovers installed launchable apps and web browsers via PackageManager <queries> without
 * requiring QUERY_ALL_PACKAGES, and identifies essential system components (launcher, dialer, IMEs)
 * that must always stay exempt from blocking to prevent locking out the phone.
 */
class InstalledAppsProvider(private val context: Context) {

    private val pm: PackageManager = context.packageManager

    @Volatile
    private var cachedDynamicExempt: Set<String>? = null

    @Volatile
    private var cachedInstalledBrowsers: Set<String>? = null

    @Volatile
    private var lastBrowserScanElapsedMs: Long = 0L

    /**
     * Dynamically discovers ALL installed web browsers (including newly installed third-party
     * or privacy browsers not in the static ID map) using the existing `<queries>` declaration
     * for `ACTION_VIEW` + `CATEGORY_BROWSABLE` + `https` — requires zero additional permissions.
     */
    fun getInstalledBrowserPackages(forceRefresh: Boolean = false): Set<String> {
        val now = SystemClock.elapsedRealtime()
        val existing = cachedInstalledBrowsers
        if (!forceRefresh && existing != null && (now - lastBrowserScanElapsedMs) in 0L..60_000L) {
            return existing
        }
        val discovered = LinkedHashSet<String>(BrowserUrlExtractor.KNOWN_BROWSER_PACKAGES)
        runCatching {
            val browseIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
            val resolved = pm.queryIntentActivities(browseIntent, PackageManager.MATCH_ALL)
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == context.packageName) continue
                if (pkg == "android" || pkg.startsWith("com.android.internal")) continue
                discovered.add(pkg)
            }
        }
        cachedInstalledBrowsers = discovered
        lastBrowserScanElapsedMs = now
        return discovered
    }

    fun getDynamicExemptPackages(forceRefresh: Boolean = false): Set<String> {
        if (!forceRefresh) {
            cachedDynamicExempt?.let { return it }
        }
        val exempt = mutableSetOf<String>()
        exempt.add(context.packageName)

        // Default & installed Home launchers (so user is never trapped outside home screen)
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo?.packageName }
                .forEach { exempt.add(it) }
            pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.let { exempt.add(it) }
        }

        // Default Phone dialer (emergency & voice calls must always work)
        runCatching {
            val dialIntent = Intent(Intent.ACTION_DIAL)
            pm.resolveActivity(dialIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.let { exempt.add(it) }
        }

        // Active / enabled Input Methods (keyboards)
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.forEach { imi ->
                exempt.add(imi.packageName)
            }
        }

        cachedDynamicExempt = exempt
        return exempt
    }

    suspend fun loadLaunchableApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val exempt = getDynamicExemptPackages(forceRefresh = true)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launcherIntent, 0)

        val seen = LinkedHashMap<String, InstalledAppInfo>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            if (seen.containsKey(pkg)) continue

            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = runCatching { info.loadLabel(pm)?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg

            seen[pkg] = InstalledAppInfo(
                packageName = pkg,
                label = label,
                isSystemApp = isSystem,
                isAlwaysExempt = pkg in exempt
            )
        }

        seen.values.sortedWith(
            compareBy<InstalledAppInfo> { it.isAlwaysExempt }
                .thenBy { it.label.lowercase() }
        )
    }

    fun getAppLabel(packageName: String): String {
        return runCatching {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        }.getOrElse { packageName }
    }

    fun loadAppIcon(packageName: String): Drawable? {
        return runCatching { pm.getApplicationIcon(packageName) }.getOrNull()
    }

    fun getLaunchIntent(packageName: String): Intent? {
        return pm.getLaunchIntentForPackage(packageName)
    }
}
