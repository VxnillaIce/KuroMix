package com.kuromify.kuromix.core

import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** Runs shell commands as root through libsu's shared shell (configured in [com.kuromify.kuromix.KuroMix]). */
object Root {
    data class Out(val code: Int, val stdout: String, val stderr: String) {
        val ok get() = code == 0
    }

    /** null = not checked yet. */
    val granted = MutableStateFlow<Boolean?>(null)

    fun run(command: String): Out = try {
        val r = Shell.cmd(command).exec()
        Out(r.code, r.out.joinToString("\n").trim(), r.err.joinToString("\n").trim())
    } catch (e: Exception) {
        Out(-1, "", e.message ?: "su unavailable")
    }

    suspend fun exec(command: String): Out = withContext(Dispatchers.IO) { run(command) }

    suspend fun check(): Boolean {
        val ok = withContext(Dispatchers.IO) { runCatching { Shell.getShell().isRoot }.getOrDefault(false) }
        granted.value = ok
        return ok
    }
}
