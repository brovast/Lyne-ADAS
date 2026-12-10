package com.lyne.adas.l1.config

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * "Use Lyne as the home screen" — the launcher role, strictly opt-in.
 *
 * The manifest declares `.LauncherHome`, a disabled activity-alias over MainActivity with only
 * MAIN+HOME (no LAUNCHER category, so it adds no second icon). Nothing changes for a driver who
 * never opens Settings > 主屏幕: enabling the alias is what makes Lyne a home candidate, and only
 * then does the platform either ask its own "become the home app?" question (API 29+, through
 * RoleManager) or open its home-app page (API 26-28). Switching it off disables the alias again,
 * which takes Lyne out of the role and hands the Home key back to the phone's own launcher.
 */
object HomeLauncher {

    /** MAIN + HOME: the intent the platform sends when the driver presses Home. */
    private fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    /**
     * Lyne's own home activity, looked up instead of hard-coded: the applicationId carries a
     * `.debug` suffix and a renamed alias must not leave callers pointing at nothing.
     */
    fun selfComponent(context: Context): ComponentName? = runCatching {
        context.packageManager
            .queryIntentActivities(homeIntent(), PackageManager.MATCH_DISABLED_COMPONENTS)
            .firstOrNull { it.activityInfo?.packageName == context.packageName }
            ?.activityInfo?.let { ComponentName(it.packageName, it.name) }
    }.getOrNull()

    /** Whether Lyne is currently offered as a home screen at all (the alias is enabled). */
    fun isOffered(context: Context): Boolean = runCatching {
        // No MATCH_DISABLED_COMPONENTS here: only an enabled alias is a home candidate.
        context.packageManager.queryIntentActivities(homeIntent(), 0)
            .any { it.activityInfo?.packageName == context.packageName }
    }.getOrDefault(false)

    /** Enables or disables the alias; false when this build has no home alias at all. */
    fun setOffered(context: Context, on: Boolean): Boolean {
        val component = selfComponent(context) ?: return false
        return runCatching {
            context.packageManager.setComponentEnabledSetting(
                component,
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            true
        }.getOrDefault(false)
    }

    /** Whether Lyne is the phone's default home right now. */
    fun isDefaultHome(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles != null && runCatching { roles.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false)) {
                return runCatching { roles.isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)
            }
        }
        // Pre-roles Android: the preferred home activity is what the resolver picks without asking.
        val home = runCatching {
            context.packageManager.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull()?.activityInfo?.packageName
        return home == context.packageName
    }

    /** The platform's own "make Lyne the home app?" dialog; null where it has no such dialog. */
    fun roleRequestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        if (!runCatching { roles.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false)) return null
        return runCatching { roles.createRequestRoleIntent(RoleManager.ROLE_HOME) }.getOrNull()
    }

    /** The system page where either launcher can be picked by hand. */
    fun openHomeAppSettings(context: Context): Boolean {
        val pages = buildList {
            add(Intent(Settings.ACTION_HOME_SETTINGS))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            add(Intent(Settings.ACTION_SETTINGS))
        }
        return pages.any { page ->
            runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    /**
     * Hands the Home key back to the phone's own launcher: the alias goes away, so the platform no
     * longer has Lyne to resolve to, and the launcher that is left is brought to the front at once
     * instead of waiting for the next Home press.
     */
    fun returnToSystemLauncher(context: Context): Boolean {
        if (!setOffered(context, false)) return openHomeAppSettings(context)
        val back = runCatching { context.startActivity(homeIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return back.isSuccess || openHomeAppSettings(context)
    }
}
