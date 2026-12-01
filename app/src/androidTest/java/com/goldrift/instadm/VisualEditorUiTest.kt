package com.goldrift.instadm

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.SettingsStore
import com.goldrift.instadm.data.appearanceProfile
import com.goldrift.instadm.ui.settings.ChatAppearanceSettings
import com.goldrift.instadm.ui.theme.InstaDMTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VisualEditorUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun liveHexDraftSurvivesRecreationAndCannotApplyAfterReplacement() {
        val writes = mutableListOf<AppSettings>()
        val store = SettingsStore(persist = { writes += it })
        val restore = StateRestorationTester(compose)
        restore.setContent {
            InstaDMTheme(dynamicColor = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ChatAppearanceSettings(store.current.appearanceProfile(), store.appearanceRevision, store::applyAppearanceDraft)
                }
            }
        }
        val color = compose.onNodeWithTag("appearance-color-Accent")
        val apply = compose.onNodeWithTag("appearance-apply-top")
        val discard = compose.onNodeWithTag("appearance-discard-top")
        color.performScrollTo().performTextReplacement("#12")
        apply.performScrollTo().assertIsNotEnabled()
        discard.assertIsEnabled()
        compose.runOnIdle { assertEquals(0, writes.size) }
        restore.emulateSavedInstanceStateRestore()
        apply.performScrollTo().assertIsNotEnabled()
        discard.performClick()
        discard.assertIsNotEnabled()
        color.performScrollTo().performTextReplacement("#112233")
        apply.performScrollTo().assertIsEnabled()
        compose.runOnIdle { assertEquals(null, store.current.chatAppearance.accentRgb) }
        restore.emulateSavedInstanceStateRestore()
        apply.performScrollTo().assertIsEnabled()
        compose.runOnIdle { store.setAppearanceProfile(store.current.appearanceProfile()) }
        apply.assertIsNotEnabled()
        discard.assertIsNotEnabled()
        color.performScrollTo().performTextReplacement("#abcdef")
        apply.performScrollTo().performClick()
        apply.assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(0xabcdef, store.current.chatAppearance.accentRgb)
            assertEquals(1, writes.size)
        }
    }
}
