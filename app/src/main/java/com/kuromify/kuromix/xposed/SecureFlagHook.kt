package com.kuromify.kuromix.xposed

import android.view.SurfaceView
import android.view.Window
import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Code mirror: Google Wallet and bank apps mark their code screens as secure (FLAG_SECURE), which
 * makes screenshots black, so the code could not be found. This clears the flag, only inside the
 * apps you put in KuroMix's LSPosed scope.
 */
object SecureFlagHook {
    fun install() {
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        try {
            XposedHelpers.findAndHookMethod(
                Window::class.java, "setFlags", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        param.args[0] = (param.args[0] as Int) and secure.inv()
                    }
                },
            )
        } catch (t: Throwable) {
            XposedBridge.log("KuroMix: Window.setFlags hook failed: $t")
        }
        // Dialogs, popups and windows added directly through WindowManager
        val wmg = runCatching { Class.forName("android.view.WindowManagerGlobal") }.getOrNull()
        if (wmg != null) for (name in listOf("addView", "updateViewLayout")) {
            XposedBridge.hookAllMethods(wmg, name, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    param.args.forEach { a ->
                        if (a is WindowManager.LayoutParams) a.flags = a.flags and secure.inv()
                    }
                }
            })
        }
        try {
            XposedHelpers.findAndHookMethod(
                SurfaceView::class.java, "setSecure", Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        param.args[0] = false
                    }
                },
            )
        } catch (_: Throwable) {
        }
    }
}
