package com.goldrift.instadm.ui.profile

import org.json.JSONObject

/** Account details returned by the Go profile RPC. */
data class Profile(
    val protocolVersion: String,
    val igId: String,
    val fbid: Long,
    val username: String,
    val name: String,
    val avatarUrl: String,
    val isVerified: Boolean,
    val following: Boolean,
    val blocking: Boolean,
    val isRestricted: Boolean,
) {
    val displayName: String get() = name.ifBlank { username }
    val handle: String get() = if (username.isBlank()) "" else "@$username"
}

/**
 * Maps the normalized Go profile JSON. The Go side omits an empty photo URL and
 * false friendship flags, so the optional fields read as empty strings and
 * false booleans here.
 */
fun JSONObject.toProfile(): Profile = Profile(
    protocolVersion = optString("protocol_version"),
    igId = optString("ig_id"),
    fbid = optLong("fbid"),
    username = optString("username"),
    name = optString("name"),
    avatarUrl = optString("avatar_url"),
    isVerified = optBoolean("is_verified"),
    following = optBoolean("following"),
    blocking = optBoolean("blocking"),
    isRestricted = optBoolean("is_restricted"),
)
