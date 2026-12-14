package com.kuromify.kuromix.xposed

import com.kuromify.kuromix.bridge.CardBridge
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Modifier

/**
 * Hooks the HyperOS rear-screen app (com.xiaomi.subscreencenter).
 *
 * When the rear screen enters AOD or turns off, SubScreenCenterApp brings its own launcher
 * (SubScreenLauncher) to the front of display 1, which covers and stops KuroMix. It does that in a
 * method that takes a reason string ("aod" / "display-off") and logs "Start SubScreen Home reason".
 * The method skips itself when the rear foreground package is subscreencenter's own; we extend that
 * to KuroMix.
 *
 * The method and field names are obfuscated and change between versions (seen on
 * subscreencenter 1.0.2611061453 as `f(String)` and field `n`), so nothing is looked up by name:
 *  - every `(String) -> void` instance method of SubScreenCenterApp is hooked, but only calls whose
 *    argument is one of [HOME_REASONS] are considered;
 *  - KuroMix counts as "in front" when any String field of the app object equals KuroMix's package
 *    (the obfuscated "rear top package" field).
 */
object SubScreenGuard {
    private const val APP_CLASS = "com.xiaomi.subscreencenter.SubScreenCenterApp"
    private val HOME_REASONS = setOf("aod", "display-off")

    fun install(cl: ClassLoader) {
        val app = XposedHelpers.findClassIfExists(APP_CLASS, cl)
        if (app == null) {
            XposedBridge.log("KuroMix: $APP_CLASS not found, rear guard off")
            return
        }
        val stringFields = app.declaredFields
            .filter { it.type == String::class.java && !Modifier.isStatic(it.modifiers) }
            .onEach { it.isAccessible = true }
        val candidates = app.declaredMethods.filter {
            !Modifier.isStatic(it.modifiers) &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.contentEquals(arrayOf(String::class.java))
        }
        if (stringFields.isEmpty() || candidates.isEmpty()) {
            XposedBridge.log("KuroMix: SubScreenCenterApp layout not recognised, rear guard off")
            return
        }
        val hook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val reason = param.args[0] as? String ?: return
                if (reason !in HOME_REASONS) return
                val self = param.thisObject ?: return
                val romiOnTop = stringFields.any { runCatching { it.get(self) }.getOrNull() == CardBridge.SELF }
                XposedBridge.log("KuroMix: rear home request '$reason' (${param.method.name}), KuroMix on top: $romiOnTop")
                if (romiOnTop) {
                    param.result = null // keep KuroMix in front instead of SubScreenLauncher
                }
            }
        }
        candidates.forEach { XposedBridge.hookMethod(it, hook) }
        XposedBridge.log("KuroMix: rear guard on (${candidates.size} candidate methods)")
    }
}
