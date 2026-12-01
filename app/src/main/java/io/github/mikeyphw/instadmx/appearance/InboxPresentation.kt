package io.github.mikeyphw.instadmx.appearance

import com.goldrift.instadm.data.ThemeMode

/** Filtering applies to the loaded page only. Never change unread state or source order. */
fun <T> visibleInboxRows(rows: List<T>, showFilter: Boolean, unreadOnly: Boolean, isUnread: (T) -> Boolean): List<T> =
    if (showFilter && unreadOnly) rows.filter(isUnread) else rows

fun InboxAppearance.showPreview(isTyping: Boolean): Boolean = previews || isTyping

fun InboxAppearance.hasTrailingMetadata(unread: Boolean, timestamp: String): Boolean =
    unread || (timestamps && timestamp.isNotBlank())

fun inboxHasOlderAction(hasMore: Boolean, loading: Boolean, failed: Boolean): Boolean =
    hasMore || loading || failed

fun shouldAutoLoadInbox(filtering: Boolean, hasMore: Boolean, loading: Boolean, failed: Boolean,
                        refreshing: Boolean, lastVisible: Int?, totalItems: Int): Boolean =
    !filtering && hasMore && !loading && !failed && !refreshing &&
        lastVisible != null && totalItems > 0 && lastVisible >= totalItems - 3

fun inboxCursorAdvanced(requested: String, next: String): Boolean =
    next.isNotBlank() && requested.trim() != next.trim()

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

enum class AppearanceColorSlot { Accent, Outgoing, Incoming;
    fun rgb(chat: ChatAppearance): Int? = when (this) {
        Accent -> chat.accentRgb
        Outgoing -> chat.outgoingRgb
        Incoming -> chat.incomingRgb
    }
    fun update(chat: ChatAppearance, rgb: Int?): ChatAppearance = when (this) {
        Accent -> chat.copy(accentRgb = rgb)
        Outgoing -> chat.copy(outgoingRgb = rgb)
        Incoming -> chat.copy(incomingRgb = rgb)
    }
}

private fun appearanceColorTexts(profile: AppearanceProfile) = AppearanceColorSlot.entries.map {
    it.rgb(profile.chat)?.let(::appearanceRgbText).orEmpty()
}

/** Saved editor state is bound to both the profile and its replacement revision. */
data class AppearanceDraft(
    val base: AppearanceProfile,
    val value: AppearanceProfile = base,
    val revision: Long = 0,
    private val colors: List<String> = appearanceColorTexts(value),
) {
    fun colorText(slot: AppearanceColorSlot) = colors[slot.ordinal]
    fun invalidColor(slot: AppearanceColorSlot): Boolean = colorText(slot).let { it.isNotEmpty() && parseAppearanceRgb(it) == null }
    val hasInvalidColor: Boolean get() = AppearanceColorSlot.entries.any(::invalidColor)
    val isDirty: Boolean get() = value != base || colors != appearanceColorTexts(base)
    val canApply: Boolean get() = value != base && !hasInvalidColor
    fun canApplyTo(current: AppearanceProfile, currentRevision: Long): Boolean =
        canApply && base == current && revision == currentRevision

    fun withValue(next: AppearanceProfile): AppearanceDraft = copy(value = next, colors = AppearanceColorSlot.entries.map { slot ->
        if (slot.rgb(value.chat) == slot.rgb(next.chat)) colorText(slot) else slot.rgb(next.chat)?.let(::appearanceRgbText).orEmpty()
    })
    fun preset(preset: AppearancePreset): AppearanceDraft = AppearanceDraft(base, preset.applyTo(value), revision)
    fun discard(): AppearanceDraft = AppearanceDraft(base, revision = revision)
    fun editColor(slot: AppearanceColorSlot, text: String): AppearanceDraft {
        val bounded = text.take(MAX_COLOR_INPUT).replace('\u0000', '\ufffd')
        val rgb = parseAppearanceRgb(bounded)
        val next = if (bounded.isEmpty() || rgb != null) value.copy(chat = slot.update(value.chat, rgb)) else value
        return copy(value = next, colors = colors.mapIndexed { index, old -> if (index == slot.ordinal) bounded else old })
    }
    fun encode(): String = (listOf(revision.toString(), base.encode(), value.encode()) + colors).joinToString("\u0000")
    companion object {
        private const val MAX_COLOR_INPUT = 32
        fun restore(raw: String, current: AppearanceProfile, revision: Long = 0): AppearanceDraft {
            val clean = AppearanceDraft(current, revision = revision)
            if (raw.length > AppearanceProfile.MAX_BYTES * 2 + 25 + MAX_COLOR_INPUT * 3) return clean
            val fields = raw.split('\u0000')
            if (fields.size != 6 || fields[0].toLongOrNull() != revision || AppearanceProfile.decode(fields[1]) != current) return clean
            val value = AppearanceProfile.decode(fields[2]) ?: return clean
            val colors = fields.drop(3)
            if (colors.any { it.length > MAX_COLOR_INPUT }) return clean
            for (slot in AppearanceColorSlot.entries) {
                val text = colors[slot.ordinal]
                val rgb = parseAppearanceRgb(text)
                if ((text.isEmpty() || rgb != null) && slot.rgb(value.chat) != rgb) return clean
            }
            return AppearanceDraft(current, value, revision, colors)
        }
    }
}
