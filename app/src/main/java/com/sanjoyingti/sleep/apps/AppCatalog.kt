package com.sanjoyingti.sleep.apps

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.net.toUri

/** An app as shown in the list. */
data class InstalledApp(val pkg: String, val label: String)

/** Reads the installed apps from the phone. Every call here can take a moment; not for the UI thread. */
class AppCatalog(private val context: Context) {

    private val pm: PackageManager = context.packageManager

    /** Everything with an icon on the home screen, except this app and Shizuku, which are never cut off. */
    fun launchable(): List<InstalledApp> =
        pm.queryIntentActivities(LAUNCHER, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName && it.packageName != CutRules.SHIZUKU }
            .map { InstalledApp(it.packageName, it.loadLabel(pm).toString()) }
            .sortedBy { it.label.lowercase() }

    /**
     * What keeps internet until the user says otherwise: the browsers, and Google's search app
     * because the search bar on the home screen opens its results there.
     */
    fun defaultAllowed(): Set<String> {
        val web = Intent(Intent.ACTION_VIEW, "https://example.com".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers = pm.queryIntentActivities(web, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
        val search = listOf(GOOGLE_SEARCH).filter(::isInstalled)
        return (browsers + search).toSet() - CutRules.CALL_APPS.toSet() - context.packageName
    }

    fun toCut(allowed: Set<String>?): List<String> {
        val launchable = pm.queryIntentActivities(LAUNCHER, 0)
            .mapTo(HashSet()) { it.activityInfo.packageName }
        val installed = pm.getInstalledApplications(0).map {
            Candidate(
                pkg = it.packageName,
                uid = it.uid,
                system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                launchable = it.packageName in launchable,
            )
        }
        return CutRules.toCut(installed, allowed ?: defaultAllowed(), context.packageName)
    }

    fun isInstalled(pkg: String): Boolean =
        runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess

    companion object {
        /** Android announces these when an app is installed or removed. */
        val CHANGES = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }

        private const val GOOGLE_SEARCH = "com.google.android.googlequicksearchbox"
        private val LAUNCHER: Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    }
}
