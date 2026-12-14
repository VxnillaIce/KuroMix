package com.kuromify.kuromix

import android.app.Application
import com.kuromify.kuromix.bridge.CardBridge
import com.kuromify.kuromix.core.RearController
import com.kuromify.kuromix.core.Root
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.lyrics.LyricsController
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KuroMix : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        // Configure libsu once, globally, before any Shell.getShell() call.
        Shell.enableVerboseLogging = true
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
        )

        // Rear Lyrics + Code Mirror
        Settings.init(this)
        LyricsController.start(this)
        RearController.start(this)
        CardBridge.start(this)
        scope.launch { Root.check() }
    }
}
