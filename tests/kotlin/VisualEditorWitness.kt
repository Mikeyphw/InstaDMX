import io.github.mikeyphw.instadmx.appearance.AppearanceThemeMode
import io.github.mikeyphw.instadmx.appearance.AppearanceColorSlot
import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearancePreset
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearance
import io.github.mikeyphw.instadmx.appearance.InboxAppearance
import com.goldrift.instadm.data.*

fun main() {
    val default = AppearanceProfile()
    val nonDefault = AppearanceProfile(AppearanceThemeMode.Dark, false, ChatAppearance(
        accentRgb = 0x123456, outgoingRgb = 0x654321, incomingRgb = 0xabcdef,
        swipeReply = false, doubleTapReaction = false, inbox = InboxAppearance(filterBar = true)))
    var checks = 0
    for (base in listOf(default, nonDefault)) for (revision in listOf(0L, 1L, 123456789L, Long.MAX_VALUE)) {
        val clean = AppearanceDraft(base, revision = revision)
        check(!clean.isDirty && !clean.canApply)
        for (slot in AppearanceColorSlot.entries) {
            val original = slot.rgb(base.chat)
            val valid = clean.editColor(slot, "#012aBC")
            check(slot.rgb(valid.value.chat) == 0x012abc)
            check(valid.canApply && valid.canApplyTo(base, revision))
            check(AppearanceDraft.restore(valid.encode(), base, revision) == valid)
            check(!valid.canApplyTo(base, revision xor 1L))
            check(AppearanceDraft.restore(valid.encode(), base, revision xor 1L) == AppearanceDraft(base, revision = revision xor 1L))
            check(!valid.canApplyTo(base.copy(dynamicColor = !base.dynamicColor), revision))
            for (bad in listOf("#", "12", "#12345", "#12345g", "12345!", "#abcdef0".take(7).replace('f','z'))) {
                val invalid = valid.editColor(slot, bad)
                check(invalid.hasInvalidColor && invalid.isDirty && !invalid.canApply)
                check(slot.rgb(invalid.value.chat) == 0x012abc)
                check(AppearanceDraft.restore(invalid.encode(), base, revision) == invalid)
                val other = invalid.withValue(invalid.value.copy(dynamicColor = !invalid.value.dynamicColor))
                check(other.colorText(slot) == bad && !other.canApply)
                check(other.discard() == clean)
                check(invalid.editColor(slot, "").let { !it.hasInvalidColor && slot.rgb(it.value.chat) == null })
                for (preset in AppearancePreset.entries) {
                    val p = invalid.preset(preset)
                    check(!p.hasInvalidColor && p.value.chat.swipeReply == base.chat.swipeReply && p.value.chat.doubleTapReaction == base.chat.doubleTapReaction)
                    check(AppearanceDraft.restore(p.encode(), base, revision) == p)
                    checks++
                }
                checks++
            }
            check(clean.editColor(slot, "\u0000").let { it.hasInvalidColor && !it.canApply && AppearanceDraft.restore(it.encode(), base, revision) == it })
            check(clean.editColor(slot, "12345678".repeat(20)).let { it.hasInvalidColor && !it.canApply && it.colorText(slot).length == 32 && AppearanceDraft.restore(it.encode(), base, revision) == it })
            check(clean.editColor(slot, "").let { slot.rgb(it.value.chat) == null && it.canApply == (original != null) })
            check(valid.discard() == clean)
            check(AppearanceDraft.restore(valid.encode() + "\u0000extra", base, revision) == clean)
            val fields = valid.encode().split('\u0000').toMutableList()
            fields[3 + slot.ordinal] = "#999999"
            check(AppearanceDraft.restore(fields.joinToString("\u0000"), base, revision) == clean)
            checks += 12
        }
        val all = clean.editColor(AppearanceColorSlot.Accent, "123456")
            .editColor(AppearanceColorSlot.Outgoing, "abcdef")
            .editColor(AppearanceColorSlot.Incoming, "fedcba")
        check(all.value.chat.accentRgb == 0x123456 && all.value.chat.outgoingRgb == 0xabcdef && all.value.chat.incomingRgb == 0xfedcba)
        check(AppearanceProfile.decode(all.value.encode()) == all.value)
        checks += 2
    }
    println("PASS: $checks visual editor color, preset, revision, restoration and profile cases")
}
