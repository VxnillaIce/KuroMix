package com.kuromify.kuromix.core

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display

/**
 * The rear display. On Xiaomi's dual-screen phones it is usually display 1. It is not a public
 * display, so we launch onto it with root (`am start --display`), the same way ZHITool/MRSS do.
 */
object RearDisplay {
    private const val FALLBACK_ID = 1

    fun displayId(context: Context): Int {
        Settings.rearDisplayId.value.takeIf { it >= 0 }?.let { return it }
        return visibleRear(context)?.displayId ?: FALLBACK_ID
    }

    /** The rear display if this app can see it without root, else null. */
    fun visibleRear(context: Context): Display? {
        val dm = context.getSystemService(DisplayManager::class.java)
        return dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }
    }

    fun describe(context: Context): String {
        val dm = context.getSystemService(DisplayManager::class.java)
        val others = dm.displays.filter { it.displayId != Display.DEFAULT_DISPLAY }
        val id = displayId(context)
        return if (others.isEmpty()) {
            "Using display $id (not visible to apps without root; normal on HyperOS)"
        } else {
            others.joinToString { d ->
                val m = android.util.DisplayMetrics().also { @Suppress("DEPRECATION") d.getRealMetrics(it) }
                "#${d.displayId} ${d.name} ${m.widthPixels}×${m.heightPixels}"
            } + " · using $id"
        }
    }

    /** Aspect ratio (w/h) of the rear display for previews, if known. */
    fun aspect(context: Context): Float {
        val d = context.getSystemService(DisplayManager::class.java).getDisplay(displayId(context)) ?: return 1.6f
        val m = android.util.DisplayMetrics().also { @Suppress("DEPRECATION") d.getRealMetrics(it) }
        return if (m.heightPixels > 0) m.widthPixels.toFloat() / m.heightPixels else 1.6f
    }

    /** Starts [cls] on the rear display. Root first, then plain ActivityOptions if the display is visible. */
    suspend fun launch(context: Context, cls: Class<*>): Boolean {
        val id = displayId(context)
        val component = "${context.packageName}/${cls.name}"
        if (Root.granted.value != false) {
            val r = Root.exec("am start --display $id --activity-no-animation -f 0x10000000 -n $component")
            if (r.ok && !r.stdout.contains("Error") && !r.stderr.contains("Error")) {
                wake(context)
                return true
            }
            Log.w("KuroMix", "root launch failed: ${r.stdout} ${r.stderr}")
        }
        val dm = context.getSystemService(DisplayManager::class.java)
        if (dm.getDisplay(id) == null) return false // never fall back to the main screen
        return try {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(id)
            context.startActivity(
                Intent(context, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                opts.toBundle(),
            )
            true
        } catch (e: Exception) {
            Log.w("KuroMix", "launch on display $id failed", e)
            false
        }
    }

    /** Wakes the rear display (KEYCODE_WAKEUP on that display). */
    suspend fun wake(context: Context) {
        if (Root.granted.value == true) Root.exec("input -d ${displayId(context)} keyevent 224")
    }
}
