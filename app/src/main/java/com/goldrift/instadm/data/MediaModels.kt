package com.goldrift.instadm.data

import io.github.mikeyphw.instadmx.media.limitedMediaPolicy
import org.json.JSONArray

/** Parses the `media` array from a normalized Go message or realtime event. */
fun parseMedia(json: JSONArray?): List<MessageMedia> {
    if (json == null || json.length() == 0) return emptyList()
    val result = ArrayList<MessageMedia>(json.length())
    for (index in 0 until json.length()) {
        val item = json.optJSONObject(index) ?: continue
        val type = item.optString("type")
        val url = item.optString("url")
        val fallbackUrl = item.optString("fallback_url")
        val previewUrl = item.optString("preview_url")
        val previewFallbackUrl = item.optString("preview_fallback_url")
        val policy = limitedMediaPolicy(item.opt("view_once"), item.opt("view_mode"))
        if (policy.restricted) {
            result += MessageMedia(type = type, url = "", partIndex = index, viewOnce = true, viewMode = policy.wireMode)
            continue
        }
        // A reel can arrive without a preview; keep it so the play card
        // and the media-ID download still work.
        if (type !in setOf("reel", "post", "story") && url.isBlank() && fallbackUrl.isBlank() &&
            previewUrl.isBlank() && previewFallbackUrl.isBlank()
        ) {
            continue
        }
        result += MessageMedia(
            type = type,
            url = url,
            fallbackUrl = fallbackUrl,
            previewUrl = previewUrl,
            previewFallbackUrl = previewFallbackUrl,
            width = item.optInt("width"),
            height = item.optInt("height"),
            durationMs = item.optInt("duration_ms"),
            partIndex = index,
            waveform = parseWaveform(item.optJSONArray("waveform")),
            attachmentFbid = item.optString("attachment_fbid"),
            targetId = item.optString("target_id"),
            shortcode = item.optString("shortcode"),
            targetUrl = item.optString("target_url"),
            altText = item.optString("alt_text"),
            title = item.optString("title"),
            subtitle = item.optString("subtitle"),
        )
    }
    return result
}

/** Parses a waveform array into amplitudes in the 0..1 range. */
fun parseWaveform(json: JSONArray?): List<Float> {
    if (json == null || json.length() == 0) return emptyList()
    val result = ArrayList<Float>(json.length())
    for (index in 0 until json.length()) {
        val value = json.optDouble(index, 0.0)
        if (value.isNaN()) {
            result += 0f
        } else {
            result += value.coerceIn(0.0, 1.0).toFloat()
        }
    }
    return result
}

/** Parses a persisted waveform column. Invalid JSON yields no waveform. */
fun parseWaveform(raw: String?): List<Float> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching { parseWaveform(JSONArray(raw)) }.getOrDefault(emptyList())
}

/** Serializes amplitudes for Room and the Go waveform field. */
fun waveformJson(waveform: List<Float>): String {
    if (waveform.isEmpty()) return ""
    return waveform.joinToString(prefix = "[", postfix = "]", separator = ",") { value ->
        value.coerceIn(0f, 1f).toString()
    }
}
