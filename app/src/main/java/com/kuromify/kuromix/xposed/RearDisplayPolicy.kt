package com.kuromify.kuromix.xposed

import com.kuromify.kuromix.bridge.CardBridge
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * system_server hooks (LSPosed scope "System Framework").
 *
 * HyperOS's ActivityStarterImpl.isAllowedToStartOnRearDisplay(ActivityRecord) refuses rear-screen
 * starts while the phone is locked unless the package is in its built-in SECONDARY_DISPLAY_WHITE_PACKAGE
 * set. KuroMix is allowed there so lyrics and codes still appear on the rear screen when locked.
 * (Unlocked starts are allowed by the miui.rear.policy meta-data in the manifest.)
 */
object RearDisplayPolicy {
    private const val STARTER = "com.android.server.wm.ActivityStarterImpl"

    fun install(cl: ClassLoader) {
        val starter = XposedHelpers.findClassIfExists(STARTER, cl)
        if (starter == null) {
            XposedBridge.log("KuroMix: $STARTER not found, locked rear starts not patched")
            return
        }
        val allowRomi = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.result == true) return
                val record = param.args.firstOrNull() ?: return
                val pkg = runCatching { XposedHelpers.getObjectField(record, "packageName") as? String }.getOrNull()
                    ?: runCatching { XposedHelpers.getObjectField(record, "packageName") }.getOrNull()?.toString()
                if (pkg == CardBridge.SELF) param.result = true
            }
        }
        val hooked = starter.declaredMethods.filter {
            it.name == "isAllowedToStartOnRearDisplay" && it.returnType == java.lang.Boolean.TYPE
        }.onEach { XposedBridge.hookMethod(it, allowRomi) }
        XposedBridge.log("KuroMix: patched ${hooked.size} rear-display start check(s)")
    }
}
