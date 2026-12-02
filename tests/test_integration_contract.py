"""Ensure host integration cannot regain fork-owned persistence or callback fanout."""
from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[1]
U=ROOT/'app/src/main/java/com/goldrift/instadm'
F=ROOT/'app/src/main/java/io/github/mikeyphw/instadmx'
class IntegrationContractTests(unittest.TestCase):
    def test_screen_uses_one_fork_port_and_one_presentation(self):
        screen=(U/'ui/settings/SettingsScreen.kt').read_text()
        app=(U/'ui/InstaDmApp.kt').read_text()
        fork=(F/'settings/ForkSettings.kt').read_text()
        self.assertIn('forkSettings: ForkSettingsPort',screen)
        self.assertIn('forkSettings = settingsState',app)
        self.assertEqual(screen.count('rememberForkSettingsPresentation(forkSettings)'),1)
        for marker in ('onAppearanceProfileChange', 'onMediaCacheLimitChange', 'appearanceRevision:', 'onApplyAppearanceDraft:'):
            self.assertNotIn(marker,screen)
        for marker in ('port::setAppearanceProfile','port::applyAppearanceDraft','port::setMediaCacheLimit','val snapshot = port.forkSnapshot'):
            self.assertIn(marker,fork)
    def test_persistence_keeps_legacy_keys_in_one_owner_and_one_editor(self):
        host=(U/'data/SettingsStore.kt').read_text()
        codec=(F/'integration/ForkPreferenceCodec.kt').read_text()
        adapter=(F/'settings/ForkPreferences.kt').read_text()
        self.assertIn('"instadm.settings"',host)
        for key in ('chat_appearance','appearance_revision','media_cache_limit_mib'):
            self.assertNotIn('"'+key+'"',host)
            self.assertEqual(codec.count('"'+key+'"'),1)
        self.assertIn('ForkPreferences.load(prefs)',host)
        self.assertIn('ForkPreferences.save(this, ForkSettingsSnapshot.from(settings, revision))',host)
        self.assertEqual(host.count('prefs.edit {'),1)
        self.assertNotIn('.apply()',adapter)
        self.assertNotIn('.commit()',adapter)
        self.assertIn('themeMode = ThemeMode.fromStored',host)
        self.assertIn('backgroundSyncMode = BackgroundSyncMode.fromStored',host)
