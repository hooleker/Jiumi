// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.access

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Uses the root manager once per command. The monitor is started only after switching to shell;
 * package changes the shell may not make run as root through [asRoot].
 */
class RootShell(context: Context) {
    enum class State { UNCHECKED, CHECKING, UNAVAILABLE, SHELL_FAILED, READY }

    private val prefs = context.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE)
    private val launcher = File(context.applicationInfo.nativeLibraryDir, "libjiumi_shell.so")
    private val readers = Executors.newCachedThreadPool { Thread(it, "root-shell").apply { isDaemon = true } }
    private val _state = MutableStateFlow(State.UNCHECKED)
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile var lastDiagnostic: String? = null
        private set
    val ready: Boolean get() = state.value == State.READY
    /** A prior successful check allows an interrupted session to try to resume after an update. */
    val wasReady: Boolean get() = prefs.getBoolean(KEY_GRANTED, false)

    @Synchronized fun authorize() {
        _state.value = State.CHECKING
        runAsShell(":", AUTH_TIMEOUT_MS)
    }

    @Synchronized fun shell(command: String, timeoutMs: Long, prepareDir: String? = null): Boolean =
        runAsShell(command, timeoutMs, prepareDir)

    /**
     * Runs [command] as root (uid 0) and returns its output, or null when root could not be had.
     * Leaves the readiness [state] alone: it describes starting the monitor.
     */
    @Synchronized internal fun asRoot(command: String, timeoutMs: Long): RootCommandResult? {
        val script = "[ \"\$(/system/bin/id -u)\" = 0 ] || exit 97\nprintf '%s\\n' $ROOT_GRANTED\n$command"
        val process = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (error: IOException) {
            Log.w(TAG, "Could not launch su", error)
            return null
        }
        val output = readers.submit<String> { process.inputStream.bufferedReader().readText() }
        return try {
            process.outputStream.close()
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) return null
            val text = output.get(2, TimeUnit.SECONDS)
            // Only what follows our marker is the command's; the manager may print before it.
            if (ROOT_GRANTED !in text) null else RootCommandResult(process.exitValue(), text.substringAfter(ROOT_GRANTED).trim())
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            Log.w(TAG, "Root command failed", error)
            null
        } finally {
            process.destroyForcibly()
            output.cancel(true)
        }
    }

    private fun runAsShell(command: String, timeoutMs: Long, prepareDir: String? = null): Boolean {
        val shellScript = "printf '%s\\n' $SHELL_READY\n$command"
        val prepareArgs = if (prepareDir != null) " --prepare ${quote(prepareDir)}" else ""
        val script = "case \"\$(/system/bin/id -u)\" in " +
            "0|2000) printf '%s\\n' $ROOT_GRANTED ;; *) exit 1 ;; esac\n" +
            "exec ${quote(launcher.absolutePath)}$prepareArgs ${quote(shellScript)}"
        val process = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (error: IOException) {
            Log.w(TAG, "Could not launch su", error)
            publish(State.UNAVAILABLE)
            return false
        }

        // Manager warnings and command output may share the stream. Only our stage markers count.
        val observed = AtomicReference(State.UNAVAILABLE)
        val details = ArrayDeque<String>()
        val output = readers.submit {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.trim()
                    when (line) {
                        ROOT_GRANTED -> observed.compareAndSet(State.UNAVAILABLE, State.SHELL_FAILED)
                        SHELL_READY -> observed.compareAndSet(State.SHELL_FAILED, State.READY)
                        else -> if (line.isNotEmpty()) synchronized(details) {
                            if (details.size >= MAX_DIAGNOSTIC_LINES) details.removeFirst()
                            details.addLast(line.take(200))
                        }
                    }
                }
            }
        }
        return try {
            process.outputStream.close()
            if (process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                output.get(2, TimeUnit.SECONDS)
                val ok = observed.get() == State.READY && process.exitValue() == 0
                if (ok) {
                    lastDiagnostic = null
                } else {
                    val tail = synchronized(details) { details.joinToString(" | ") }.take(MAX_DIAGNOSTIC_CHARS)
                    lastDiagnostic = "state=${observed.get()} exit=${process.exitValue()}" +
                        (if (tail.isNotEmpty()) " output=$tail" else "")
                    Log.w(TAG, "Root shell failed: $lastDiagnostic")
                }
                ok
            } else {
                val tail = synchronized(details) { details.joinToString(" | ") }.take(MAX_DIAGNOSTIC_CHARS)
                lastDiagnostic = "timeout at ${observed.get()}" + (if (tail.isNotEmpty()) " output=$tail" else "")
                Log.w(TAG, "Root command timed out: $lastDiagnostic")
                false
            }
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            lastDiagnostic = "error at ${observed.get()}: ${error.javaClass.simpleName}"
            Log.w(TAG, "Root command failed at ${observed.get()}", error)
            false
        } finally {
            process.destroyForcibly()
            output.cancel(true)
            publish(observed.get())
        }
    }

    private fun publish(next: State) {
        if (next != State.READY) Log.w(TAG, "Root access check: $next")
        if (wasReady != (next == State.READY)) prefs.edit().putBoolean(KEY_GRANTED, next == State.READY).apply()
        _state.value = next
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private companion object {
        const val TAG = "JiumiRoot"
        const val KEY_GRANTED = "root_granted"
        const val ROOT_GRANTED = "__JIUMI_ROOT_GRANTED__"
        const val SHELL_READY = "__JIUMI_SHELL_READY__"
        const val AUTH_TIMEOUT_MS = 30_000L
        const val MAX_DIAGNOSTIC_LINES = 10
        const val MAX_DIAGNOSTIC_CHARS = 600
    }
}
