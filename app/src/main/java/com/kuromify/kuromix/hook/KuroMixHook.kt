package com.kuromify.kuromix.hook

import android.annotation.SuppressLint
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import com.kuromify.kuromix.xposed.FreezerGuard
import com.kuromify.kuromix.xposed.MusicCardHost
import com.kuromify.kuromix.xposed.RearDisplayPolicy
import com.kuromify.kuromix.xposed.SecureFlagHook
import com.kuromify.kuromix.xposed.SubScreenGuard

class KuroMixHook : IXposedHookLoadPackage {

    companion object {

        private const val TAG = "KuroMixHook"
        private const val LOG = "[KUROMIX_HOOK]"

        private const val REAR_DISPLAY_ID = 1

        private val NO_HOOK_PKGS = setOf(
            "com.android.systemui",
            "com.miui.notification",
            "com.miui.securitycenter",
            "com.miui.miinput",
            "com.miui.securitycore",
            "com.android.settings",
            "com.android.nfc",
            "com.miui.tsmclient",
            "com.unionpay.tsmservice.mi",
            "com.miui.nextpay"
        )

        private const val KUROMIX_PKG =
            "com.kuromify.kuromix"
    }

    private fun tryHook(
        name: String,
        block: () -> Unit
    ) {
        try {
            block()

            XposedBridge.log(
                "$TAG: $LOG Hook installed: $name"
            )
        } catch (t: Throwable) {
            XposedBridge.log(
                "$TAG: $LOG Failed to hook $name: " +
                        "${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    override fun handleLoadPackage(
        lpparam: XC_LoadPackage.LoadPackageParam
    ) {
        when (lpparam.packageName) {

            "android" -> {
                hookSystemServer(lpparam)
                if (lpparam.processName == "android" || lpparam.processName == "system_server") {
                    // Lets the rear lyrics / code screen open while locked.
                    RearDisplayPolicy.install(lpparam.classLoader)
                    // Keeps HyperOS's freezer from freezing KuroMix, so rear lyrics
                    // keep updating after you leave the app.
                    FreezerGuard.install(lpparam.classLoader)
                }
            }

            // Nothing to hook here any more (HyperIsland and the Mi Pay ->
            // Google Wallet remap were removed). Listed so that an old scope
            // that still includes them never reaches the FLAG_SECURE branch.
            in NO_HOOK_PKGS -> Unit


            "com.xiaomi.subscreencenter" -> {
                hookSubScreenCenter(lpparam)
                // Rear lyrics: keep the AOD launcher from covering the rear
                // lyrics/code screen, and draw lyrics in the stock music card.
                SubScreenGuard.install(lpparam.classLoader)
                MusicCardHost.install(lpparam.classLoader)
            }


            KUROMIX_PKG -> {
                hookSelf(lpparam)
            }

            // Anything else in scope is a wallet / bank app whose code
            // screens should reach the rear screen (Code mirror).
            else -> SecureFlagHook.install()
        }
    }

    private fun hookSelf(
        lpparam: XC_LoadPackage.LoadPackageParam
    ) {
        XposedBridge.log(
            "$TAG: $LOG KuroMix process loaded"
        )

        tryHook("RootShell.isModuleActive") {
            XposedHelpers.findAndHookMethod(
                "com.kuromify.kuromix.root.RootShell",
                lpparam.classLoader,
                "isModuleActive",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        param.result = true
                    }
                }
            )
        }
    }

    @SuppressLint("PrivateApi")
    private fun getSysProp(
        key: String
    ): Boolean {
        return try {
            val clazz = Class.forName(
                "android.os.SystemProperties"
            )

            val method = clazz.getMethod(
                "get",
                String::class.java,
                String::class.java
            )

            method.invoke(
                null,
                key,
                "0"
            ) == "1"

        } catch (_: Throwable) {
            false
        }
    }

    private fun hookSystemServer(
        lpparam: XC_LoadPackage.LoadPackageParam
    ) {
        XposedBridge.log(
            "$TAG: $LOG system_server loaded"
        )

        tryHook(
            "RootWindowContainer.shouldRecallTask"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.RootWindowContainer",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            val taskClass =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.Task",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            val displayClass =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.DisplayContent",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedHelpers.findAndHookMethod(
                clazz,
                "shouldRecallTask",
                taskClass,
                displayClass,
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        try {
                            val display =
                                param.args
                                    .getOrNull(1)

                            val displayId =
                                XposedHelpers.callMethod(
                                    display,
                                    "getDisplayId"
                                ) as? Int
                                    ?: return

                            if (
                                displayId ==
                                REAR_DISPLAY_ID &&
                                getSysProp(
                                    "persist.sys.kuromix.rear_keepawake"
                                )
                            ) {
                                param.result = false
                            }

                        } catch (_: Throwable) {
                        }
                    }
                }
            )
        }

        tryHook(
            "SubScreenManagerService.isSupportSubScreen"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.SubScreenManagerService",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "isSupportSubScreen",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        param.result = true
                    }
                }
            )
        }

        tryHook(
            "SubScreenManagerService.setSubDisplayPowerMode"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.SubScreenManagerService",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "setSubDisplayPowerMode",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            !getSysProp(
                                "persist.sys.kuromix.rear_keepawake"
                            )
                        ) {
                            return
                        }

                        val mode =
                            param.args
                                .firstOrNull {
                                    it is Int
                                } as? Int
                                ?: return

                        if (mode == 0) {
                            for (
                            i in param.args.indices
                            ) {
                                if (
                                    param.args[i] is Int
                                ) {
                                    param.args[i] = 2
                                }
                            }
                        }
                    }
                }
            )
        }

        tryHook(
            "SubScreenManagerService.handleSubScreenDoubleTap"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.SubScreenManagerService",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "handleSubScreenDoubleTap",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            getSysProp(
                                "persist.sys.kuromix.rear_keepawake"
                            )
                        ) {
                            param.result = null
                        }
                    }
                }
            )
        }

        tryHook(
            "ActivityStarterImpl.isAllowedToStartOnRearDisplay"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.wm.ActivityStarterImpl",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "isAllowedToStartOnRearDisplay",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            getSysProp(
                                "persist.sys.kuromix.rear_keepawake"
                            ) ||
                            getSysProp(
                                "persist.sys.kuromix.antikill"
                            )
                        ) {
                            param.result = true
                        }
                    }
                }
            )
        }

        tryHook(
            "ProcessPolicy.updateDynamicWhiteList"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.am.ProcessPolicy",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "updateDynamicWhiteList",
                object : XC_MethodHook() {

                    override fun afterHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            !getSysProp(
                                "persist.sys.kuromix.antikill"
                            )
                        ) {
                            return
                        }

                        try {
                            val result =
                                param.result

                            if (
                                result is MutableMap<*, *>
                            ) {
                                @Suppress("UNCHECKED_CAST")
                                (
                                        result as MutableMap<String, Any>
                                        )[KUROMIX_PKG] = true
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            )
        }

        tryHook(
            "ProcessPolicy.updateApplicationLockedState"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.am.ProcessPolicy",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "updateApplicationLockedState",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            !getSysProp(
                                "persist.sys.kuromix.antikill"
                            )
                        ) {
                            return
                        }

                        if (
                            param.args.any {
                                it == KUROMIX_PKG
                            }
                        ) {
                            return
                        }
                    }
                }
            )
        }

        tryHook(
            "ProcessPolicy.systemReady"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.android.server.am.ProcessPolicy",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "systemReady",
                object : XC_MethodHook() {

                    override fun afterHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            !getSysProp(
                                "persist.sys.kuromix.antikill"
                            )
                        ) {
                            return
                        }

                        try {
                            XposedHelpers.callMethod(
                                param.thisObject,
                                "updateApplicationLockedState",
                                KUROMIX_PKG,
                                -100,
                                true
                            )
                        } catch (_: Throwable) {
                        }
                    }
                }
            )
        }
    }

    private fun hookSubScreenCenter(
        lpparam: XC_LoadPackage.LoadPackageParam
    ) {
        XposedBridge.log(
            "$TAG: $LOG SubScreenCenter loaded"
        )

        tryHook(
            "SubScreenStatusManager.notifySubScreenOff"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.xiaomi.subscreencenter.SubScreenStatusManager",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "notifySubScreenOff",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            getSysProp(
                                "persist.sys.kuromix.rear_keepawake"
                            )
                        ) {
                            XposedBridge.log(
                                "$TAG: $LOG " +
                                        "Blocked notifySubScreenOff"
                            )

                            param.result = null
                        }
                    }
                }
            )
        }

        tryHook(
            "SubScreenStatusManager.getSubScreenDisplayTime"
        ) {

            val clazz =
                XposedHelpers.findClassIfExists(
                    "com.xiaomi.subscreencenter.SubScreenStatusManager",
                    lpparam.classLoader
                )
                    ?: return@tryHook

            XposedBridge.hookAllMethods(
                clazz,
                "getSubScreenDisplayTime",
                object : XC_MethodHook() {

                    override fun beforeHookedMethod(
                        param: MethodHookParam
                    ) {
                        if (
                            getSysProp(
                                "persist.sys.kuromix.rear_keepawake"
                            )
                        ) {

                            param.result =
                                24L * 60L * 60L * 1000L
                        }
                    }
                }
            )
        }
    }

}