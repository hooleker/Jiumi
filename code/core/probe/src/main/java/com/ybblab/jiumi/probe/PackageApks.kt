// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread

/** Only the package manager supplies paths. The client can select a split by index in one installation. */
internal class PackageApks(context: Context) {
    private val pm = context.packageManager

    private fun installed(pkg: String, uid: Int, user: Int): ApkSet {
        require(PackageInventory.acceptsName(pkg) && user >= 0 && uid / 100_000 == user && uid % 100_000 >= 10_000)
        // The shell process belongs to user 0. Never read that user's copy on behalf of another user.
        val info = if (user == 0) pm.getPackageInfo(pkg, 0) else {
            val number = Int::class.javaPrimitiveType!!
            PackageManager::class.java.getMethod("getPackageInfoAsUser", String::class.java, number, number)
                .invoke(pm, pkg, 0, user) as PackageInfo
        }
        val app = checkNotNull(info.applicationInfo)
        check(info.packageName == pkg && app.packageName == pkg && app.uid == uid)
        check(app.flags and ApplicationInfo.FLAG_INSTALLED != 0)
        check(app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or ApplicationInfo.FLAG_PERSISTENT) == 0)
        val splits = app.splitSourceDirs.orEmpty()
        check(splits.size == info.splitNames.orEmpty().size)
        return ApkSet(pkg, uid, info.firstInstallTime, info.lastUpdateTime, info.longVersionCode,
            (listOf(checkNotNull(app.sourceDir)) + splits).map(::File))
    }

    fun describe(pkg: String, uid: Int, user: Int): String = installed(pkg, uid, user).describe()

    fun open(pkg: String, uid: Int, user: Int, index: Int, token: String): ParcelFileDescriptor {
        val apk = installed(pkg, uid, user).select(index, token)
        // Keep the file in the shell process. The app reads a pipe and verifies its exact byte count.
        val (reader, writer) = ParcelFileDescriptor.createPipe()
        thread(isDaemon = true, name = "apk-backup") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writer).use { out ->
                    apk.inputStream().use { it.copyTo(out, 128 * 1024) }
                }
            } catch (_: IOException) {
                // A short read aborts the backup, and a client that ran out of space closes its end.
            }
        }
        return reader
    }
}

/** A fresh lookup for each read and a final lookup after copying detect package changes mid-backup. */
internal class ApkSet(
    private val pkg: String, private val uid: Int, installed: Long, updated: Long, private val version: Long,
    private val files: List<File>
) {
    private val sizes = files.map { it.length() }
    private val token: String

    init {
        check(files.isNotEmpty() && files.distinct().size == files.size)
        check(files.all { it.isAbsolute && it.isFile && it.extension == "apk" } && sizes.all { it > 0 })
        val identity = JSONArray().put(pkg).put(uid).put(installed).put(updated).put(version)
            .put(JSONArray(files.map { it.path })).put(JSONArray(sizes)).toString()
        token = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(identity.encodeToByteArray()))
    }

    fun describe(): String = JSONObject().put("pkg", pkg).put("uid", uid).put("versionCode", version)
        .put("token", token).put("sizes", JSONArray(sizes)).toString()

    fun select(index: Int, expectedToken: String): File {
        require(expectedToken == token && index in files.indices)
        return files[index]
    }
}
