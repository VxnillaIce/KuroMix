package com.kuromify.kuromix.xposed

import android.content.Context
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Runs in system_server. HyperOS's app freezer ("Greeze", com.miui.server.greeze) freezes KuroMix a
 * few seconds after you leave its app ("triggerQuickFreezeMode ... reason = quit"). While frozen,
 * KuroMix can't follow the music, look up lyrics or send them to the rear music card, so lyrics
 * only appeared while KuroMix was open. This keeps KuroMix out of the freezer.
 *
 * Seen on HyperOS OS4 (miui-services.jar). Every hook is optional: a missing method is skipped.
 */
object FreezerGuard {
    private const val PKG = "com.kuromify.kuromix"
    private const val SERVICE = "com.miui.server.greeze.GreezeManagerService"
    private const val IMMOBULUS = "com.miui.server.greeze.AurogonImmobulusMode"

    @Volatile
    private var uid = -1

    private fun ourUid(): Int {
        if (uid > 0) return uid
        uid = runCatching {
            val at = XposedHelpers.callStaticMethod(Class.forName("android.app.ActivityThread"), "currentActivityThread")
            val ctx = XposedHelpers.callMethod(at, "getSystemContext") as Context
            ctx.packageManager.getPackageUid(PKG, 0)
        }.getOrDefault(-1)
        return uid
    }

    private fun isUs(pkgOrProcess: Any?): Boolean =
        (pkgOrProcess as? String)?.let { it == PKG || it.startsWith("$PKG:") } == true

    fun install(cl: ClassLoader) {
        val service = XposedHelpers.findClassIfExists(SERVICE, cl)
        if (service == null) {
            XposedBridge.log("KuroMix: $SERVICE not found, freezer guard off")
            return
        }
        var hooked = 0

        // Quick freeze after leaving the app (what froze KuroMix): (String pkg, int uid, String reason)
        val skipQuickFreeze = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isUs(param.args.getOrNull(0))) param.result = null
            }
        }
        for (cls in listOfNotNull(service, XposedHelpers.findClassIfExists(IMMOBULUS, cl))) {
            hooked += XposedBridge.hookAllMethods(cls, "triggerQuickFreezeMode", skipQuickFreeze).size
        }

        // Greeze's own temporary whitelist: (String pkg) -> Boolean
        hooked += XposedBridge.hookAllMethods(service, "isTempWhite", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (isUs(param.args.getOrNull(0))) param.result = true
            }
        }).size

        // Freezing by uid: freezeAction(int uid, int fromWho, String reason, ...) -> Boolean
        hooked += XposedBridge.hookAllMethods(service, "freezeAction", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val u = param.args.getOrNull(0) as? Int ?: return
                if (u > 0 && u == ourUid()) param.result = false
            }
        }).size

        // Freezing a single process: freezeProcess(RunningProcess, ...) -> Boolean
        hooked += XposedBridge.hookAllMethods(service, "freezeProcess", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val proc = param.args.getOrNull(0) ?: return
                val name = runCatching { XposedHelpers.getObjectField(proc, "processName") }.getOrNull()
                val u = runCatching { XposedHelpers.getIntField(proc, "uid") }.getOrDefault(-1)
                if (isUs(name) || (u > 0 && u == ourUid())) param.result = false
            }
        }).size

        XposedBridge.log("KuroMix: freezer guard on ($hooked hooks)")
    }
}
