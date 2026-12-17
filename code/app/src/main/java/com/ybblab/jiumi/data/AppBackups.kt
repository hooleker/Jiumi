// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import com.ybblab.jiumi.probe.IProbeService
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Installation files of apps deleted from here, kept so they can be installed again. Only the APKs
 * are kept: an app's own data lives where nothing but the app (or root) can read it.
 *
 * Backups sit in this app's external files, backups/<package>/, where the monitor (as the shell)
 * can read them to install; expected APK filenames, sizes and SHA-256 digests are kept in private
 * internal storage and verified before any reinstall.
 */
class AppBackups internal constructor(
    private val root: File?,
    private val integrityFile: File? = null
) {
    constructor(context: Context) : this(
        context.getExternalFilesDir(null)?.let { File(it, "backups") },
        File(context.filesDir, INTEGRITY_FILE)
    )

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
            val digests = LinkedHashMap<String, Pair<Long, String>>()
            files.forEachIndexed { index, apk ->
                val expected = sizes.getLong(index)
                if (expected <= 0) return null
                val md = MessageDigest.getInstance("SHA-256")
                val copied = apk.outputStream().use { out ->
                    DigestInputStream(open(index, token), md).use { it.copyTo(out, 128 * 1024) }
                }
                if (copied != expected) return null
                digests[apk.name] = copied to md.digest().toHex()
            }
            icon?.let { b -> runCatching { File(staged, ICON).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
            File(staged, META).writeText(JSONObject().put("label", label).put("uid", uid).put("t", System.currentTimeMillis()).toString())
            if (JSONObject(describe()).getString("token") != token) return null
            if (files.indices.any { !files[it].isFile || files[it].length() != sizes.getLong(it) }) return null
            if (dir.exists() && !move(dir, previous)) return null
            if (!move(staged, dir)) return null
            recordIntegrity(pkg, digests)
            read(dir)?.copy(versionCode = version)
        } catch (_: Exception) {
            // Includes binder death and refusal if the installation changed before opening a split.
            null
        } finally {
            staged.deleteRecursively()
            restorePrevious(base, pkg)
        }
    }

    /**
     * Verifies every APK in [pkg]'s external backup directory against the private SHA-256 manifest
     * and Android archive metadata before handing off to privileged reinstall.
     */
    @Synchronized
    fun verifyForReinstall(pkg: String, context: Context? = null): Boolean {
        val backup = get(pkg) ?: return false
        val dir = backup.dir
        if (Files.isSymbolicLink(dir.toPath())) return false
        val apks = dir.listFiles { f -> f.name.endsWith(".apk") }.orEmpty()
        if (apks.none { it.name == "base.apk" } || apks.any { !it.isFile || Files.isSymbolicLink(it.toPath()) }) return false
        val expected = loadIntegrityEntry(pkg)
        if (expected != null) {
            if (apks.size != expected.size) return false
            for (apk in apks) {
                val (size, sha256) = expected[apk.name] ?: return false
                if (apk.length() != size || sha256Of(apk) != sha256) return false
            }
        } else if (integrityFile != null && context == null) {
            return false
        }
        if (context != null) {
            val pm = context.packageManager
            val baseInfo = runCatching {
                pm.getPackageArchiveInfo(File(dir, "base.apk").path, PackageManager.GET_SIGNING_CERTIFICATES)
            }.getOrNull() ?: return false
            if (baseInfo.packageName != pkg) return false
            val baseSigners = signerDigests(baseInfo)
            if (baseSigners.isEmpty()) return false
            for (apk in apks) {
                if (apk.name == "base.apk") continue
                val splitInfo = runCatching {
                    pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
                }.getOrNull() ?: return false
                if (splitInfo.packageName != pkg) return false
                val splitSigners = signerDigests(splitInfo)
                if (splitSigners.isNotEmpty() && splitSigners != baseSigners) return false
            }
        }
        return true
    }

    @Synchronized
    fun delete(pkg: String) {
        get(pkg)?.dir?.deleteRecursively()
        removeIntegrity(pkg)
    }

    private fun signerDigests(info: android.content.pm.PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val certs = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        val md = MessageDigest.getInstance("SHA-256")
        return certs.orEmpty().map { md.digest(it.toByteArray()).toHex() }.toSet()
    }

    private fun sha256Of(file: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().toHex()
    }.getOrNull()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun readIntegrityMap(): JSONObject {
        val file = integrityFile ?: return JSONObject()
        if (!file.isFile) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    }

    private fun writeIntegrityMap(json: JSONObject) {
        val file = integrityFile ?: return
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(json.toString())
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun recordIntegrity(pkg: String, files: Map<String, Pair<Long, String>>) {
        if (integrityFile == null) return
        val all = readIntegrityMap()
        val entry = JSONObject()
        files.forEach { (name, pair) ->
            entry.put(name, JSONObject().put("size", pair.first).put("sha256", pair.second))
        }
        all.put(pkg, entry)
        runCatching { writeIntegrityMap(all) }
    }

    private fun removeIntegrity(pkg: String) {
        if (integrityFile == null) return
        val all = readIntegrityMap()
        if (all.remove(pkg) != null) runCatching { writeIntegrityMap(all) }
    }

    private fun loadIntegrityEntry(pkg: String): Map<String, Pair<Long, String>>? {
        if (integrityFile == null) return null
        val entry = readIntegrityMap().optJSONObject(pkg) ?: return null
        val map = LinkedHashMap<String, Pair<Long, String>>()
        for (name in entry.keys()) {
            val row = entry.optJSONObject(name) ?: return null
            val size = row.optLong("size", -1L)
            val sha = row.optString("sha256")
            if (size <= 0 || sha.length != 64) return null
            map[name] = size to sha
        }
        return map.takeIf { it.isNotEmpty() }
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
        if (Files.isSymbolicLink(dir.toPath())) return null
        val meta = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull() ?: return null
        val apks = dir.listFiles { f -> f.name.endsWith(".apk") }.orEmpty()
        if (apks.none { it.name == "base.apk" } || apks.any { !it.isFile || Files.isSymbolicLink(it.toPath()) || it.length() == 0L }) return null
        return Backup(dir.name, meta.optString("label", dir.name), meta.optInt("uid", -1), meta.optLong("t"), apks.sumOf { it.length() }, dir)
    }

    private companion object {
        const val PREVIOUS = ".previous-"
        const val META = "meta.json"
        const val ICON = "icon.png"
        const val INTEGRITY_FILE = "backup_integrity.json"
    }
}
