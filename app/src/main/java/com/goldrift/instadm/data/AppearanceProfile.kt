package com.goldrift.instadm.data

/** Versioned, appearance-only settings. Never exports account or privacy data. */
data class AppearanceProfile(
    val themeMode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
) {
    fun encode(): String = "instadmx-appearance-v1\n${themeMode.storedValue}\n$dynamicColor\n"

    companion object {
        fun decode(raw: String): AppearanceProfile? {
            if (raw.length > 256) return null
            val lines = raw.split('\n')
            if (lines.size != 4 || lines[0] != "instadmx-appearance-v1" || lines[3].isNotEmpty()) return null
            val mode = ThemeMode.entries.firstOrNull { it.storedValue == lines[1] } ?: return null
            val dynamic = when (lines[2]) {
                "true" -> true
                "false" -> false
                else -> return null
            }
            return AppearanceProfile(mode, dynamic)
        }
    }
}

fun AppSettings.appearanceProfile(): AppearanceProfile = AppearanceProfile(themeMode, dynamicColor)

fun AppSettings.withAppearanceProfile(profile: AppearanceProfile): AppSettings =
    copy(themeMode = profile.themeMode, dynamicColor = profile.dynamicColor)
