// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import com.ybblab.jiumi.probe.IProbeService
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Installation files of apps deleted from here, kept so they can be installed again. Only the APKs
 * are kept: an app's own data lives where nothing but the app (or root) can read it.
 *
 * Backups sit in this app's external files, backups/<package>/, where the monitor (as the shell)
 * can read them to install; nothing else can. Each holds the APKs, meta.json and icon.png.
 */
class AppBackups internal constructor(private val root: File?) {
    constructor(context: Context) : this(context.getExternalFilesDir(null)?.let { File(it, "backups") })

    /** [versionCode] pins an uninstall to the APKs just copied. It is needed only during this operation. */
    data class Backup(val pkg: String, val label: String, val uid: Int, val t: Long, val bytes: Long, val dir: File,
                      val versionCode: Long? = null)

    @Synchronized
    fun list(): List<Backup> {
        val base = root ?: return emptyList()
        val dirs = base.listFiles { f -> f.isDirectory }.orEmpty()
        dirs.map { it.name }.filter { it.startsWith(PREVIOUS) }
            .map { it.removePrefix(PREVIOUS) }.filter(Management::isPackageName).forEach { restorePrevious(base, it) }
        return base.listFiles { f -> f.isDirectory && Management.isPackageName(f.name) }.orEmpty()
            .mapNotNull(::read).sortedByDescending { it.t }
    }

    @Synchronized
    fun get(pkg: String): Backup? = if (Management.isPackageName(pkg)) root?.let { base ->
        restorePrevious(base, pkg)
        read(File(base, pkg))
    } else null

    fun icon(pkg: String): Bitmap? = get(pkg)?.let { b -> File(b.dir, ICON).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } }

    /** Use the monitor's view for the whole set, including splits Android may hide from this app. */
    fun create(service: IProbeService, pkg: String, uid: Int, label: String, icon: Bitmap?): Backup? =
        create(pkg, uid, label, icon, { service.packageApks(pkg, uid) }) { index, token ->
            ParcelFileDescriptor.AutoCloseInputStream(service.openPackageApk(pkg, uid, index, token))
        }

    @Synchronized
    internal fun create(pkg: String, uid: Int, label: String, icon: Bitmap?, describe: () -> String,
                        open: (Int, String) -> InputStream): Backup? {
        val base = root ?: return null
        if (!Management.isPackageName(pkg)) return null
        val dir = File(base, pkg)
        val staged = File(base, ".new-$pkg")
        val previous = File(base, "$PREVIOUS$pkg")
        restorePrevious(base, pkg)
        if (previous.exists()) return null
        staged.deleteRecursively()
        if (!staged.mkdirs()) return null
        return try {
            val manifest = JSONObject(describe())
            if (manifest.getString("pkg") != pkg || manifest.getInt("uid") != uid) return null
            val token = manifest.getString("token")
            val version = manifest.getLong("versionCode")
            val sizes = manifest.getJSONArray("sizes")
            if (token.isBlank() || version < 0 || sizes.length() == 0) return null
            val files = List(sizes.length()) { index -> File(staged, if (index == 0) "base.apk" else "split_$index.apk") }
            files.forEachIndexed { index, apk ->
                val expected = sizes.getLong(index)
                if (expected <= 0) return null
                val copied = apk.outputStream().use { out -> open(index, token).use { it.copyTo(out, 128 * 1024) } }
                if (copied != expected) return null
            }
            icon?.let { b -> runCatching { File(staged, ICON).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
            File(staged, META).writeText(JSONObject().put("label", label).put("uid", uid).put("t", System.currentTimeMillis()).toString())
            if (JSONObject(describe()).getString("token") != token) return null
            if (files.indices.any { !files[it].isFile || files[it].length() != sizes.getLong(it) }) return null
            if (dir.exists() && !move(dir, previous)) return null
            if (!move(staged, dir)) return null
            read(dir)?.copy(versionCode = version)
        } catch (_: Exception) {
            // Includes binder death and refusal if the installation changed before opening a split.
            null
        } finally {
            staged.deleteRecursively()
            restorePrevious(base, pkg)
        }
    }

    @Synchronized
    fun delete(pkg: String) {
        get(pkg)?.dir?.deleteRecursively()
    }

    /** Restores the previous complete backup if the process died between the two renames. */
    private fun restorePrevious(base: File, pkg: String) {
        val dir = File(base, pkg)
        val previous = File(base, "$PREVIOUS$pkg")
        if (!previous.exists()) return
        if (read(dir) != null) {
            previous.deleteRecursively()
        } else if (read(previous) != null && (!dir.exists() || dir.deleteRecursively())) {
            move(previous, dir)
        }
    }

    private fun move(from: File, to: File): Boolean = runCatching {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }.isSuccess

    private fun read(dir: File): Backup? {
        val meta = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull() ?: return null
        val apks = dir.listFiles { f -> f.name.endsWith(".apk") }.orEmpty()
        if (apks.none { it.name == "base.apk" } || apks.any { !it.isFile || it.length() == 0L }) return null
        return Backup(dir.name, meta.optString("label", dir.name), meta.optInt("uid", -1), meta.optLong("t"), apks.sumOf { it.length() }, dir)
    }

    private companion object {
        const val PREVIOUS = ".previous-"
        const val META = "meta.json"
        const val ICON = "icon.png"
    }
}
