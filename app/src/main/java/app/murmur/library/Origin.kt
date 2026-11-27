package app.murmur.library

import android.app.Activity
import android.content.Context
import android.os.Build

/** How an item was added to the library, stored in [DocMeta.via]. */
object Origin {
    /** Sent with the share sheet or Direct Share (Read aloud now, Add to queue, Save for later, Open in Murmur). */
    const val SHARED = "shared"
    /** Selected text, read with "Read aloud with Murmur". */
    const val SELECTION = "selection"
    /** A file or web link opened with Murmur from another app. */
    const val OPENED = "opened"
    /** The clipboard: the Read aloud shortcut, or the copied-link card in the library. */
    const val CLIPBOARD = "clipboard"
    /** Paste text in the library's Add menu. */
    const val PASTED = "pasted"
    /** Web page link in the library's Add menu. */
    const val LINK = "link"
    /** A file chosen in the library's Add menu. */
    const val PICKER = "picker"

    /** Packages that pass a share along rather than send it: the share sheet and Murmur itself. */
    private val PASS_THROUGH = setOf("android", "com.android.intentresolver", "com.google.android.intentresolver")

    /**
     * The name of the app that sent [activity]'s intent, when Android says which one. This is a
     * best guess: Android 14 only confirms the sender when it opts in, and otherwise the referrer
     * is whatever the sending app or the share sheet reports.
     */
    fun senderName(activity: Activity): String? {
        val pkg = (if (Build.VERSION.SDK_INT >= 34) activity.launchedFromPackage else null)
            ?: activity.referrer?.takeIf { it.scheme == "android-app" }?.host
            ?: return null
        if (pkg == activity.packageName || pkg in PASS_THROUGH) return null
        return appName(activity, pkg)
    }

    /** True when [activity] was started by Murmur itself. */
    fun fromSelf(activity: Activity): Boolean {
        val pkg = (if (Build.VERSION.SDK_INT >= 34) activity.launchedFromPackage else null)
            ?: activity.referrer?.takeIf { it.scheme == "android-app" }?.host
        return pkg == activity.packageName
    }

    @Suppress("DEPRECATION") // The flags overload needs Android 13.
    private fun appName(context: Context, pkg: String): String? = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() && it != pkg }
}
