package io.github.mikeyphw.instadmx.media

/** Sender policy, not an observation of how many views remain. */
internal enum class LimitedMediaPolicy(val wireMode: String) {
    Ordinary(""), Once("viewed"), Replay("replayed"), Unknown("unknown");

    val restricted: Boolean get() = this != Ordinary
}

/** Only an absent/false boolean and absent/empty mode are ordinary media.
 * Noncanonical types and future policy names must not grant permission. */
internal fun limitedMediaPolicy(flag: Any?, mode: Any?): LimitedMediaPolicy {
    if (flag != null && flag !is Boolean) return LimitedMediaPolicy.Unknown
    if (mode != null && mode !is String) return LimitedMediaPolicy.Unknown
    return when (mode) {
        "viewed" -> LimitedMediaPolicy.Once
        "replayed" -> LimitedMediaPolicy.Replay
        null, "" -> if (flag == true) LimitedMediaPolicy.Unknown else LimitedMediaPolicy.Ordinary
        else -> LimitedMediaPolicy.Unknown
    }
}
