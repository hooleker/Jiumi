// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * What an installed app is, as Android itself describes it: its versions and SDK levels, signing
 * certificates and the other apps signed alike, its native libraries and its declared components.
 * Nothing is interpreted: names are shown as the package declares them.
 */
data class AppProfile(
    val pkg: String,
    val versionName: String?,
    val versionCode: Long,
    val targetSdk: Int,
    val minSdk: Int,
    val installedAt: Long,
    val updatedAt: Long,
    /** Bytes of the APK and its splits; null when they could not be read. */
    val apkBytes: Long?,
    val splits: Int,
    val sharedUserId: String?,
    /** Other packages running under the same UID. */
    val sharedUidPeers: List<String>,
    val cleartextTraffic: Boolean,
    val debuggable: Boolean,
    /** SHA-256 of each signing certificate, as upper-case hex pairs joined by colons. */
    val signers: List<String>,
    /** Other installed packages signed by the same certificates. */
    val sameSigner: List<String>,
    /** Native libraries as "abi/name.so"; null when the APKs could not be read. */
    val nativeLibraries: List<String>?,
    val requestedPermissions: List<String>,
    val components: List<Component>,
    /** Installer package name reported by PackageManager; null when unknown or preinstalled. */
    val installer: String? = null,
    /** Storage usage from StorageStatsManager; null when usage access is unavailable. */
    val storage: StorageUsage? = null,
    val sourceDir: String? = null,
    val dataDir: String? = null,
    val externalDataDir: String? = null
) {
    enum class Kind(val id: String) { ACTIVITY("activity"), SERVICE("service"), RECEIVER("receiver"), PROVIDER("provider") }

    /** App, user-data and cache bytes as reported by Android StorageStatsManager. */
    data class StorageUsage(val appBytes: Long, val dataBytes: Long, val cacheBytes: Long) {
        val totalBytes: Long get() = appBytes + dataBytes + cacheBytes
    }

    /** [enabled] is the state now, a change made at runtime included; [boot] marks a receiver of the boot broadcasts. */
    data class Component(val kind: Kind, val name: String, val exported: Boolean, val enabled: Boolean, val boot: Boolean = false)

    fun toJson(): JSONObject = JSONObject()
        .put("package", pkg).put("version_name", versionName).put("version_code", versionCode)
        .put("target_sdk", targetSdk).put("min_sdk", minSdk).put("installed_at", Csv.time(installedAt)).put("updated_at", Csv.time(updatedAt))
        .put("installer", installer)
        .put("apk_bytes", apkBytes).put("splits", splits)
        .put("storage_total_bytes", storage?.totalBytes)
        .put("storage_app_bytes", storage?.appBytes)
        .put("storage_data_bytes", storage?.dataBytes)
        .put("storage_cache_bytes", storage?.cacheBytes)
        .put("apk_path", sourceDir).put("data_dir", dataDir).put("external_data_dir", externalDataDir)
        .put("shared_user_id", sharedUserId)
        .put("shared_uid_packages", JSONArray(sharedUidPeers)).put("uses_cleartext_traffic", cleartextTraffic)
        .put("debuggable", debuggable).put("signing_sha256", JSONArray(signers)).put("same_signer_packages", JSONArray(sameSigner))
        .put("native_libraries", nativeLibraries?.let(::JSONArray)).put("requested_permissions", JSONArray(requestedPermissions))
        .put("components", JSONArray(components.map {
            JSONObject().put("kind", it.kind.id).put("name", it.name).put("exported", it.exported).put("enabled", it.enabled)
                .put("boot_receiver", it.boot)
        }))

    companion object {
        private const val MAX_CACHED_PROFILES = 64
        private val cache = object : LinkedHashMap<String, AppProfile>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AppProfile>?): Boolean =
                size > MAX_CACHED_PROFILES
        }
        private var signerIndex: Pair<Int, Map<String, List<String>>>? = null

        /**
         * Reads [pkg] for this user, including live storage stats when permitted; null when not
         * installed or hidden from this app.
         */
        fun read(context: Context, pkg: String): AppProfile? {
            val base = read(context.packageManager, pkg, context.getExternalFilesDir(null)?.path) ?: return null
            val storage = readStorage(context, pkg)
            return if (storage == base.storage) base else base.copy(storage = storage)
        }

        /**
         * Reads [pkg] for this user; null when it is not installed or hidden from this app. Kept until
         * the app is updated, so it opens again at once.
         */
        fun read(pm: PackageManager, pkg: String, ownExternalFilesDir: String? = null): AppProfile? {
            val base = runCatching {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_PERMISSIONS or
                    PackageManager.MATCH_DISABLED_COMPONENTS)
            }.getOrNull() ?: return null
            synchronized(cache) { cache[pkg]?.takeIf { it.updatedAt == base.lastUpdateTime }?.let { return it } }
            val app = base.applicationInfo ?: return null
            // Read kind by kind: an app with many components can be too large to pass in one answer. Asked once
            // with the disabled ones and once without, the system itself says which are off, in two calls, not one per component.
            fun names(flag: Int, pick: (PackageInfo) -> Array<out ComponentInfo>?): List<ComponentInfo> =
                runCatching { pick(pm.getPackageInfo(pkg, flag)).orEmpty().toList() }.getOrDefault(emptyList())
            val boot = listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED).flatMap { action ->
                runCatching {
                    pm.queryBroadcastReceivers(Intent(action).setPackage(pkg), PackageManager.MATCH_DISABLED_COMPONENTS)
                        .mapNotNull { it.activityInfo?.name }
                }.getOrDefault(emptyList())
            }.toSet()
            fun components(flag: Int, kind: Kind, pick: (PackageInfo) -> Array<out ComponentInfo>?): List<Component> {
                // A disabled app lists none as on; its components then say what the app declares.
                val on = if (app.enabled) names(flag, pick).mapTo(HashSet()) { it.name } else null
                return names(flag or PackageManager.MATCH_DISABLED_COMPONENTS, pick).map { c ->
                    Component(kind, c.name, c.exported, on?.contains(c.name) ?: c.enabled, kind == Kind.RECEIVER && c.name in boot)
                }
            }
            val components = components(PackageManager.GET_ACTIVITIES, Kind.ACTIVITY) { it.activities } +
                components(PackageManager.GET_SERVICES, Kind.SERVICE) { it.services } +
                components(PackageManager.GET_RECEIVERS, Kind.RECEIVER) { it.receivers } +
                components(PackageManager.GET_PROVIDERS, Kind.PROVIDER) { it.providers }
            val apks = listOfNotNull(app.sourceDir) + app.splitSourceDirs.orEmpty()
            val sizes = apks.map { runCatching { java.io.File(it).length().takeIf { n -> n > 0 } }.getOrNull() }
            val signers = signers(base)
            val installer = runCatching {
                val info = pm.getInstallSourceInfo(pkg)
                info.installingPackageName ?: info.initiatingPackageName ?: info.originatingPackageName
            }.getOrNull()?.takeIf { it.isNotBlank() }
            return AppProfile(
                pkg = pkg,
                versionName = base.versionName,
                versionCode = base.longVersionCode,
                targetSdk = app.targetSdkVersion,
                minSdk = app.minSdkVersion,
                installedAt = base.firstInstallTime,
                updatedAt = base.lastUpdateTime,
                apkBytes = if (sizes.isNotEmpty() && sizes.all { it != null }) sizes.sumOf { it ?: 0L } else null,
                splits = app.splitSourceDirs?.size ?: 0,
                sharedUserId = base.sharedUserId,
                sharedUidPeers = runCatching { pm.getPackagesForUid(app.uid).orEmpty().filter { it != pkg }.sorted() }.getOrDefault(emptyList()),
                cleartextTraffic = app.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0,
                debuggable = app.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                signers = signers,
                sameSigner = signers.flatMap { signedBy(pm)[it].orEmpty() }.filter { it != pkg }.distinct().sorted(),
                nativeLibraries = nativeLibraries(apks, app.nativeLibraryDir),
                requestedPermissions = base.requestedPermissions.orEmpty().toList(),
                components = components,
                installer = installer,
                sourceDir = app.sourceDir?.takeIf { it.isNotBlank() },
                dataDir = app.dataDir?.takeIf { it.isNotBlank() },
                externalDataDir = externalDataPath(ownExternalFilesDir, pkg, Process.myUid() / 100_000)
            ).also { synchronized(cache) { cache[pkg] = it } }
        }

        private fun readStorage(context: Context, pkg: String): StorageUsage? = runCatching {
            val stats = context.getSystemService(StorageStatsManager::class.java) ?: return null
            val app = context.packageManager.getApplicationInfo(pkg, 0)
            val result = stats.queryStatsForPackage(app.storageUuid, pkg, Process.myUserHandle())
            StorageUsage(
                appBytes = result.appBytes.coerceAtLeast(0L),
                dataBytes = (result.dataBytes - result.cacheBytes).coerceAtLeast(0L),
                cacheBytes = result.cacheBytes.coerceAtLeast(0L)
            )
        }.getOrNull()

        /** Derives `/storage/.../Android/data/<pkg>` from this app's own external files directory. */
        internal fun externalDataPath(ownExternalFilesDir: String?, pkg: String, userId: Int): String {
            val marker = "/Android/data/"
            val root = ownExternalFilesDir?.substringBefore(marker)?.takeIf { it.isNotEmpty() && marker in ownExternalFilesDir }
                ?: "/storage/emulated/$userId"
            return "$root$marker$pkg"
        }

        /**
         * Every installed package by the certificates it is signed with, read once and again only when
         * the system says some package changed since.
         */
        private fun signedBy(pm: PackageManager): Map<String, List<String>> = synchronized(this) {
            val known = signerIndex
            if (known != null && pm.getChangedPackages(known.first) == null) return known.second
            val sequence = pm.getChangedPackages(0)?.sequenceNumber ?: 0
            val all = runCatching { pm.getInstalledPackages(PackageManager.GET_SIGNING_CERTIFICATES) }.getOrDefault(emptyList())
            val index = HashMap<String, MutableList<String>>()
            all.forEach { info -> signers(info).forEach { index.getOrPut(it) { ArrayList() } += info.packageName } }
            signerIndex = sequence to index
            index
        }

        private fun signers(info: PackageInfo): List<String> {
            val signing = info.signingInfo ?: return emptyList()
            val certificates = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
            return certificates.orEmpty().map { digest(it.toByteArray()) }.distinct()
        }

        /** The .so entries of the APKs, as "abi/name.so"; the extracted copies when the APKs cannot be opened. */
        internal fun nativeLibraries(apks: List<String>, extracted: String?): List<String>? {
            val found = sortedSetOf<String>()
            var read = false
            for (path in apks) {
                runCatching {
                    ZipFile(path).use { zip ->
                        read = true
                        zip.entries().asSequence().map { it.name }.mapNotNull(::libraryEntry).forEach { found += it }
                    }
                }
            }
            if (read) return found.toList()
            val dir = extracted?.let { java.io.File(it) }?.takeIf { it.isDirectory } ?: return null
            return dir.listFiles().orEmpty().filter { it.name.endsWith(".so") }.map { "${dir.name}/${it.name}" }.sorted()
        }

        /** "lib/arm64-v8a/libfoo.so" as "arm64-v8a/libfoo.so"; null for anything else. */
        internal fun libraryEntry(name: String): String? {
            val parts = name.split('/')
            return if (parts.size == 3 && parts[0] == "lib" && parts[2].endsWith(".so") && parts[1].isNotEmpty()) "${parts[1]}/${parts[2]}" else null
        }

        private fun digest(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }
    }
}
