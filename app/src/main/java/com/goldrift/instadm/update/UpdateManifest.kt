package com.goldrift.instadm.update

import io.github.mikeyphw.instadmx.updater.UpdateApk
import io.github.mikeyphw.instadmx.updater.UpdateSecurity
import org.json.JSONObject
import org.json.JSONTokener

data class UpdateManifest(
    val version: String,
    val versionCode: Long,
    val notes: String,
    val apks: Map<String, UpdateApk>,
) {
    /** The device's own ABI preference order decides, so arm64 wins over a 32-bit fallback. */
    fun apkFor(supportedAbis: List<String>): UpdateApk? =
        supportedAbis.firstNotNullOfOrNull { apks[it] }

    fun isNewerThan(installedVersionCode: Long): Boolean = versionCode > installedVersionCode

    companion object {
        const val URL =
            "https://github.com/Mikeyphw/InstaDMX/releases/latest/download/latest.json"

        /** Null on any malformed input; a bad APK entry is dropped, not repaired. */
        fun parse(json: String): UpdateManifest? = runCatching {
            if (json.length > UpdateSecurity.MAX_MANIFEST_BYTES || json.toByteArray(Charsets.UTF_8).size > UpdateSecurity.MAX_MANIFEST_BYTES) return null
            if ('\u0000' in json) return null
            val tokener = JSONTokener(json)
            val root = tokener.nextValue() as? JSONObject ?: return null
            if (tokener.nextClean() != '\u0000') return null
            val version = root.opt("version") as? String
            if (version == null) return null
            val versionCode = UpdateSecurity.versionCode(version) ?: return null
            if (UpdateSecurity.integer(root.opt("versionCode")) != versionCode) return null
            val notes = when (val raw = root.opt("notes")) {
                null, JSONObject.NULL -> ""
                is String -> raw
                else -> return null
            }
            val entries = root.optJSONObject("apks") ?: return null
            val apks = entries.keys().asSequence()
                .mapNotNull { abi ->
                    val apk = entries.optJSONObject(abi)?.let { parseApk(version, abi, it) }
                        ?: return@mapNotNull null
                    abi to apk
                }
                .toMap()
            if (apks.isEmpty()) return null
            UpdateManifest(version, versionCode, notes, apks)
        }.getOrNull()

        private fun parseApk(version: String, abi: String, json: JSONObject): UpdateApk? {
            val url = json.opt("url") as? String ?: return null
            val sha256 = json.opt("sha256") as? String ?: return null
            return UpdateSecurity.apk(version, abi, url, json.opt("size"), sha256)
        }
    }
}
