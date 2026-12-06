"""The fork-owned source boundary must survive upstream integrations."""
import pathlib
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'app/src/main/java'
FORK = SOURCE / 'io/github/mikeyphw/instadmx'
UPSTREAM = SOURCE / 'com/goldrift/instadm'
OWNED = {
    'appearance': ['AppearanceProfile', 'InboxPresentation', 'ChatAppearance', 'ChatAppearanceSettings'],
    'media': ['AttachmentPolicy', 'LimitedMediaPolicy', 'MediaCache', 'MediaExportPolicy',
              'ConversationMedia', 'ConversationMediaSheet', 'MediaExport'],
    'settings': ['BoundedDocument', 'ForkSettings', 'ForkPreferences'],
    'integration': ['ForkSettingsPort', 'ForkPreferenceCodec'],
    'sync': ['AdaptiveSyncPolicy', 'AdaptiveSyncCoordinator', 'AdaptiveSyncOptions'],
    'updater': ['UpdateHttp', 'UpdateSecurity'],
}


class ForkIsolationTests(unittest.TestCase):
    def test_fork_implementation_has_one_owner(self):
        for domain, names in OWNED.items():
            for name in names:
                with self.subTest(name=name):
                    target = FORK / domain / (name + '.kt')
                    self.assertTrue(target.is_file(), target)
                    self.assertEqual(target.read_text().splitlines()[0],
                                     'package io.github.mikeyphw.instadmx.' + domain)
                    self.assertEqual(list(UPSTREAM.rglob(name + '.kt')), [])

    def test_settings_routes_have_one_fork_owned_implementation(self):
        screen = (UPSTREAM / 'ui/settings/SettingsScreen.kt').read_text()
        fork = (FORK / 'settings/ForkSettings.kt').read_text()
        self.assertIn('forkAppearanceItems(', screen)
        self.assertIn('ForkCacheLimitSetting(', screen)
        for marker in ('ActivityResultContracts.CreateDocument', 'ActivityResultContracts.OpenDocument',
                       'AppearanceProfile.decode', 'ChatAppearanceSettings(', 'MediaCacheLimit.entries',
                       'instadmx-upstream.json'):
            self.assertNotIn(marker, screen)
            self.assertIn(marker, fork)
        self.assertIn('BackgroundSyncModeGroup(', screen)

    def test_fork_string_resources_have_no_duplicates(self):
        values = ROOT / 'app/src/main/res/values'
        upstream = ET.parse(values / 'strings.xml').getroot()
        fork = ET.parse(values / 'instadmx_strings.xml').getroot()
        names = [n.attrib['name'] for n in fork if n.tag == 'string']
        self.assertGreater(len(names), 50)
        self.assertTrue(all(n.startswith(('instadmx_', 'idmx_')) for n in names))
        self.assertEqual(len(names), len(set(names)))
        upstream_names = {n.attrib['name'] for n in upstream if n.tag == 'string'}
        self.assertFalse(set(names) & upstream_names)
        self.assertFalse(any(n.startswith(('instadmx_', 'idmx_')) for n in upstream_names))
        references = set()
        for path in SOURCE.rglob('*.kt'):
            references.update(re.findall(r'R\.string\.((?:idmx|instadmx)_[a-z0-9_]+)', path.read_text()))
        self.assertFalse(references - set(names), references - set(names))

    def test_required_jvm_roster_resolves_to_relocated_tests(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location('compat', ROOT / 'scripts/instadmx_compat.py')
        compat = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(compat)
        classes = {}
        for p in (ROOT / 'app/src/test/java').rglob('*.kt'):
            src = p.read_text()
            package = re.search(r'^package (\S+)', src, re.MULTILINE)
            if package:
                for name in re.findall(r'^class (\w+Test)\b', src, re.MULTILINE):
                    classes[package[1] + '.' + name] = p
        required = compat.REQUIRED_JVM_SUITES
        self.assertFalse(required - classes.keys(), required - classes.keys())
        self.assertEqual(len(required), 23)
        self.assertEqual(sum(n.startswith('io.github.mikeyphw.instadmx.') for n in required), 9)
