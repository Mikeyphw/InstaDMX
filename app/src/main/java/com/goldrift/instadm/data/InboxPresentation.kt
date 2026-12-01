package com.goldrift.instadm.data

/** Filtering applies to the loaded page only. Never change unread state or source order. */
fun <T> visibleInboxRows(rows: List<T>, showFilter: Boolean, unreadOnly: Boolean, isUnread: (T) -> Boolean): List<T> =
    if (showFilter && unreadOnly) rows.filter(isUnread) else rows

fun InboxAppearance.showPreview(isTyping: Boolean): Boolean = previews || isTyping

/** Presets apply to appearance only; chat gestures remain explicitly user-controlled. */
enum class AppearancePreset { Default, Compact, Midnight, Ocean;
    fun applyTo(profile: AppearanceProfile): AppearanceProfile {
        val prior = profile.chat
        val chat = when (this) {
            Default -> ChatAppearance()
            Compact -> ChatAppearance(density = MessageDensity.Compact, inbox = InboxAppearance(density = InboxDensity.Compact, filterBar = true))
            Midnight -> ChatAppearance(amoled = true, accentRgb = 0x9aaeff, inbox = InboxAppearance(filterBar = true))
            Ocean -> ChatAppearance(accentRgb = 0x087ca7, wallpaper = ChatWallpaper.Ocean, inbox = InboxAppearance(density = InboxDensity.Spacious, filterBar = true))
        }.copy(swipeReply = prior.swipeReply, doubleTapReaction = prior.doubleTapReaction)
        return profile.copy(themeMode = if (this == Midnight) ThemeMode.Dark else if (this == Default) ThemeMode.System else profile.themeMode,
            dynamicColor = this == Default || this == Compact && profile.dynamicColor, chat = chat)
    }
}

/** Bind a saved editor draft to the exact active profile, even after recreation. */
data class AppearanceDraft(val base: AppearanceProfile, val value: AppearanceProfile = base) {
    fun encode(): String = base.encode() + "\u0000" + value.encode()
    companion object {
        fun restore(raw: String, current: AppearanceProfile): AppearanceDraft {
            if (raw.length > AppearanceProfile.MAX_BYTES * 2 + 1) return AppearanceDraft(current)
            val fields = raw.split('\u0000')
            if (fields.size != 2 || AppearanceProfile.decode(fields[0]) != current) return AppearanceDraft(current)
            return AppearanceDraft(current, AppearanceProfile.decode(fields[1]) ?: current)
        }
    }
}
