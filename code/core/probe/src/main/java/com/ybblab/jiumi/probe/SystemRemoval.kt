// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

import android.content.Intent
import android.content.IntentSender
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.VersionedPackage
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal data class RemovalTarget(val uid: Int, val version: Long, val updated: Boolean)
internal data class RemovalResult(val failure: PackageChangeFailure?, val detail: String)

private const val DELETE_KEEP_DATA = 1
private const val DELETE_SYSTEM_APP = 4

/** Omitting DELETE_SYSTEM_APP reverts the shared APK. Only do so for an explicitly selected update. */
internal fun removeSystemApp(
    keepData: Boolean, resetUpdates: Boolean,
    target: () -> RemovalTarget?, installed: () -> Boolean?,
    uninstall: (Long, Int) -> RemovalResult
): RemovalResult {
    require(!resetUpdates || !keepData)
    val unknown = RemovalResult(PackageChangeFailure.UNVERIFIED, "Package state unavailable")
    var current = target() ?: return unknown
    if (resetUpdates) {
        if (!current.updated) return RemovalResult(PackageChangeFailure.NOT_APPLIED, "No system update")
        val reset = uninstall(current.version, 0)
        val factory = target()
        if (factory == null || factory.uid != current.uid || factory.updated) {
            return if (reset.failure != null) reset else unknown
        }
        if (reset.failure != null) return RemovalResult(PackageChangeFailure.RESET_ONLY, reset.detail)
        current = factory
    }
    val result = uninstall(current.version, DELETE_SYSTEM_APP or (if (keepData) DELETE_KEEP_DATA else 0))
    return when (installed()) {
        false -> RemovalResult(null, result.detail)
        null -> RemovalResult(PackageChangeFailure.UNVERIFIED, result.detail)
        true -> when {
            resetUpdates -> RemovalResult(PackageChangeFailure.RESET_ONLY, result.detail)
            result.failure != null -> result
            else -> RemovalResult(PackageChangeFailure.NOT_APPLIED, result.detail)
        }
    }
}

/** Framework proxy in the shell process. Resolve all methods before issuing any deletion. */
internal class SystemInstaller(private val pkg: String, private val user: Int) {
    private val service = PackageEnabledBinder.connect()
    private val number = Int::class.javaPrimitiveType!!
    private val info = service.method("getPackageInfo", String::class.java,
        if (android.os.Build.VERSION.SDK_INT >= 33) Long::class.javaPrimitiveType!! else number, number)
    private val installer = service.method("getPackageInstaller").invoke(service.remote)
    private val delete = Class.forName("android.content.pm.IPackageInstaller").getMethod(
        "uninstall", VersionedPackage::class.java, String::class.java, number, IntentSender::class.java, number)

    fun target(): RemovalTarget? {
        val flags: Any = if (android.os.Build.VERSION.SDK_INT >= 33) 0L else 0
        val item = info.invoke(service.remote, pkg, flags, user) as? PackageInfo ?: return null
        val app = item.applicationInfo ?: return null
        if (item.packageName != pkg || app.flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
            app.flags and ApplicationInfo.FLAG_INSTALLED == 0) return null
        return RemovalTarget(app.uid, item.longVersionCode, app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0)
    }

    fun uninstall(version: Long, flags: Int): RemovalResult {
        val receiver = StatusReceiver()
        try {
            delete.invoke(installer, VersionedPackage(pkg, version), null, flags, receiver.sender(), user)
        } catch (e: InvocationTargetException) {
            val cause = e.targetException
            return RemovalResult(if (cause is SecurityException) PackageChangeFailure.PERMISSION_DENIED
                else PackageChangeFailure.UNVERIFIED, cause.toString())
        }
        val intent = receiver.results.poll(30, TimeUnit.SECONDS)
            ?: return RemovalResult(PackageChangeFailure.UNVERIFIED, "PackageInstaller timeout")
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val failure = when (status) {
            PackageInstaller.STATUS_SUCCESS -> null
            PackageInstaller.STATUS_FAILURE_BLOCKED -> PackageChangeFailure.POLICY_BLOCKED
            PackageInstaller.STATUS_PENDING_USER_ACTION, Int.MIN_VALUE -> PackageChangeFailure.UNVERIFIED
            else -> PackageChangeFailure.fromCommandOutput(message) ?: PackageChangeFailure.NOT_APPLIED
        }
        return RemovalResult(failure, "PackageInstaller ($status) $message")
    }

    /** IIntentSender.send starts with resultCode and Intent. Each request has its own one-shot endpoint. */
    private class StatusReceiver : Binder() {
        val results = ArrayBlockingQueue<Intent>(1)

        fun sender(): IntentSender {
            val parcel = Parcel.obtain()
            try {
                parcel.writeStrongBinder(this)
                parcel.setDataPosition(0)
                return IntentSender.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface("android.content.IIntentSender")
            data.readInt()
            data.readTypedObject(Intent.CREATOR)?.let { results.offer(it) }
            return true
        }
    }
}
