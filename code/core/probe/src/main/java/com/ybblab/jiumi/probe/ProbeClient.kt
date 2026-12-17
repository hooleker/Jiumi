// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom

/** App-side handle to the monitor. It only receives the binder the monitor offers. */
class ProbeClient(private val context: Context) {
    private val token = Binder()
    private val _service = MutableStateFlow<IProbeService?>(null)
    val service: StateFlow<IProbeService?> = _service.asStateFlow()

    /** Per-install 256-bit secret written into the monitor's 0700 config.json to authenticate PROBE_READY. */
    val sessionToken: String by lazy { loadOrCreateToken() }

    private fun loadOrCreateToken(): String {
        val prefs = context.getSharedPreferences(TOKEN_PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_TOKEN, null)
        if (existing != null && existing.length == TOKEN_HEX_LENGTH) return existing
        val bytes = ByteArray(TOKEN_HEX_LENGTH / 2).also { SecureRandom().nextBytes(it) }
        val generated = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_TOKEN, generated).apply()
        return generated
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val senderUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) sentFromUid else -1
            val binder = validate(intent, senderUid) ?: return
            val existing = _service.value?.asBinder()
            if (existing === binder || existing?.isBinderAlive == true) return
            val service = IProbeService.Stub.asInterface(binder)
            runCatching {
                check(service.protocolVersion() == ProbeProtocol.VERSION)
                service.attach(token)
                binder.linkToDeath({ if (_service.value?.asBinder() === binder) _service.value = null }, 0)
            }.onSuccess {
                _service.value = service
            }.onFailure {
                Log.w(TAG, "monitor binder rejected: ${it.javaClass.simpleName}")
            }
        }
    }

    /** Registered once per process; the sender must hold DUMP (shell) and prove possession of [sessionToken]. */
    fun register() {
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(ProbeProtocol.ACTION_READY),
            ProbeProtocol.SENDER_PERMISSION, null, ContextCompat.RECEIVER_EXPORTED
        )
    }

    fun startCommand(config: String, stopWhenDeveloperOff: Boolean = true): String =
        ProbeLaunch.startCommand(context.applicationInfo.sourceDir, context.packageName, config, stopWhenDeveloperOff)

    private fun validate(intent: Intent, senderUid: Int): IBinder? = try {
        val extras = intent.extras
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val offeredToken = extras?.getString(ProbeProtocol.EXTRA_TOKEN).orEmpty()
        val tokenOk = offeredToken.length == sessionToken.length &&
            MessageDigest.isEqual(offeredToken.toByteArray(Charsets.UTF_8), sessionToken.toByteArray(Charsets.UTF_8))
        when {
            intent.action != ProbeProtocol.ACTION_READY || extras == null -> null
            senderUid >= 0 && senderUid != ProbeProtocol.SHELL_UID -> null
            extras.getInt(ProbeProtocol.EXTRA_UID, -1) != ProbeProtocol.SHELL_UID -> null
            extras.getInt(ProbeProtocol.EXTRA_PROTOCOL, -1) != ProbeProtocol.VERSION -> null
            extras.getString(ProbeProtocol.EXTRA_SOURCE) != context.applicationInfo.sourceDir -> null
            extras.getLong(ProbeProtocol.EXTRA_UPDATED_AT, -1L) != info.lastUpdateTime -> null
            !tokenOk -> null
            else -> extras.getBinder(ProbeProtocol.EXTRA_BINDER)?.takeIf { it.isBinderAlive }
        }
    } catch (error: RuntimeException) {
        Log.w(TAG, "ignored invalid monitor offer: ${error.javaClass.simpleName}")
        null
    }

    private companion object {
        const val TAG = "JiumiProbe"
        const val TOKEN_PREFS = "jiumi_probe_auth"
        const val KEY_TOKEN = "session_token"
        const val TOKEN_HEX_LENGTH = 64
    }
}
