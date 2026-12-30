import json
import pathlib
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
FORK_SOURCE = ROOT / 'app/src/main/java/io/github/mikeyphw/instadmx'

def resource_names():
    values = ROOT / 'app/src/main/res/values'
    return [node.attrib["name"] for name in ("strings.xml", "instadmx_strings.xml")
            for node in ET.parse(values / name).getroot() if node.tag == "string"]

class ForkContractTests(unittest.TestCase):
    def test_existing_build_scripts_remain_executable(self):
        for name in ("scripts/build-dev.sh", "scripts/build-release.sh"):
            self.assertEqual((ROOT / name).stat().st_mode & 0o777, 0o755, name)
    def test_independent_app_identity(self):
        self.assertIn('applicationId = "io.github.mikeyphw.instadmx"', (ROOT / 'app/build.gradle.kts').read_text())
        self.assertEqual(ET.parse(ROOT / 'app/src/main/res/values/strings.xml').find("string[@name='app_name']").text, 'InstaDMX')
        source = ROOT / 'app/src/main/java/com/goldrift/instadm/update'
        self.assertIn('https://github.com/Mikeyphw/InstaDMX/releases/latest/download/latest.json', (source / 'UpdateManifest.kt').read_text())
        self.assertIn('context.packageName == "io.github.mikeyphw.instadmx"', (source / 'UpdateManager.kt').read_text())
    def test_release_is_not_triggered_by_upstream_tags(self):
        text = (ROOT / '.github/workflows/release.yml').read_text()
        self.assertIn('instadmx-v*', text)
        self.assertNotIn('"v*"', text)
        self.assertIn("github.repository == 'Mikeyphw/InstaDMX'", text)
    def test_source_provenance(self):
        p = json.loads((ROOT / 'config/instadmx-assets/instadmx-upstream.json').read_text())
        self.assertEqual(p['repository'], 'GoldRift/InstaDM')
        self.assertRegex(p['commit'], '^[0-9a-f]{40}$')
        self.assertRegex(p['tree'], '^[0-9a-f]{40}$')


import importlib.util
import pathlib
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('release', pathlib.Path(__file__).resolve().parents[1] / 'scripts/instadmx_release.py')
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)

class ReleaseTests(unittest.TestCase):
    def test_version_codes_monotonic_and_strict(self):
        self.assertEqual(release.version_code('1.15.0-x.1'),1150001)
        self.assertLess(release.version_code('1.15.0-x.99'),release.version_code('1.15.1-x.1'))
        self.assertLess(release.version_code('1.99.99-x.99'),release.version_code('2.0.0-x.1'))
        for bad in ('1.15.0','1.15.0-x.0','1.100.0-x.1','1.15.0-x.100','01.15.0-x.1','9999.0.0-x.1','1.0.0-x.1\n'):
            with self.assertRaises(ValueError): release.version_code(bad)
    def test_manifest_requires_exact_four_files_and_digests(self):
        with tempfile.TemporaryDirectory() as directory:
            path=pathlib.Path(directory)
            version='1.15.0-x.1'
            for abi in release.ABIS: (path/f'instadmx-{version}-{abi}.apk').write_bytes(b'abc')
            data=release.manifest(path,version,1150001)
            self.assertEqual(set(data['apks']),set(release.ABIS))
            self.assertEqual(data['apks']['arm64-v8a']['sha256'],'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
            (path/'foreign.apk').write_bytes(b'abc')
            with self.assertRaisesRegex(ValueError,'inventory'): release.manifest(path,version,1150001)
            (path/'foreign.apk').unlink()
            (path/f'instadmx-{version}-x86.apk').unlink()
            with self.assertRaisesRegex(ValueError,'Missing'): release.manifest(path,version,1150001)


import subprocess
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('sync', ROOT / 'scripts/instadmx_sync.py')
sync = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync)

class MergeTests(unittest.TestCase):
    def setUp(self):
        from tests.test_compatibility import isolate_git
        isolate_git(self)
        self.tmp = tempfile.TemporaryDirectory()
        self.repo = pathlib.Path(self.tmp.name)
        self.git('init', '-q', '-b', 'main')
        self.git('config', 'user.email', 'fixture@example.invalid')
        self.git('config', 'user.name', 'Fixture')
        self.commit('common.txt', 'base', 'base')
        self.root = self.git('rev-parse', 'HEAD')
        self.git('branch', 'upstream')
    def tearDown(self):
        self.tmp.cleanup()
    def git(self, *args):
        return subprocess.run(['git', *args], cwd=self.repo, check=True, text=True, capture_output=True).stdout.strip()
    def commit(self, file, content, message):
        (self.repo / file).write_text(content)
        self.git('add', file)
        self.git('commit', '-qm', message)
        return self.git('rev-parse', 'HEAD')
    def split(self, conflict=False):
        base = self.commit('common.txt' if conflict else 'fork.txt', 'fork', 'fork')
        self.git('checkout', '-q', 'upstream')
        upstream = self.commit('common.txt' if conflict else 'upstream.txt', 'upstream', 'upstream')
        self.git('checkout', '-q', 'main')
        return base, upstream
    def test_merge_retains_both_parents_and_contents(self):
        base, upstream = self.split()
        post = sync.prepare_merge(self.repo, base, upstream, 'v1.16.0')
        self.assertEqual(self.git('show','-s','--format=%P',post).split(), [base, upstream])
        self.assertEqual((self.repo/'fork.txt').read_text(),'fork')
        self.assertEqual((self.repo/'upstream.txt').read_text(),'upstream')
        self.assertIsNone(sync.prepare_merge(self.repo, post, upstream, 'v1.16.0'))
    def test_conflict_aborts_cleanly(self):
        base, upstream = self.split(conflict=True)
        with self.assertRaisesRegex(sync.SyncError,'conflict'):
            sync.prepare_merge(self.repo,base,upstream,'v1.16.0')
        self.assertEqual(self.git('rev-parse','HEAD'),base)
        self.assertEqual(self.git('status','--porcelain'),'')
    def test_dirty_base_refused(self):
        base, upstream = self.split()
        (self.repo/'dirty').write_text('untracked')
        with self.assertRaisesRegex(sync.SyncError,'clean'):
            sync.prepare_merge(self.repo,base,upstream,'v1.16.0')
    def test_wrong_base_refused(self):
        _base, upstream = self.split()
        with self.assertRaisesRegex(sync.SyncError,'pinned base'):
            sync.prepare_merge(self.repo,self.root,upstream,'v1.16.0')

class AutoMergeTests(unittest.TestCase):
    def test_requires_strict_ci_protection(self):
        for protection in ({"strict": False, "contexts": ["InstaDMX required CI"]}, {"strict": True, "contexts": ["Other"]}):
            with patch.object(sync, "gh", side_effect=[json.dumps({"allow_auto_merge": True, "allow_merge_commit": True}), json.dumps(protection)]) as gh:
                sync.maybe_enable_auto_merge(ROOT, 1, "a"*40)
                self.assertEqual(gh.call_count, 2)
    def test_denied_protection_read_keeps_pr_without_merge(self):
        with patch.object(sync, "gh", side_effect=[json.dumps({"allow_auto_merge": True, "allow_merge_commit": True}), sync.SyncError("denied")]) as gh:
            sync.maybe_enable_auto_merge(ROOT, 1, "a" * 40)
            self.assertEqual(gh.call_count, 2)

    def test_stale_head_is_refused(self):
        with patch.object(sync, "gh", side_effect=[json.dumps({"allow_auto_merge": True, "allow_merge_commit": True}), json.dumps({"strict": True, "contexts": ["InstaDMX required CI"]}), json.dumps({"enabled": True}), json.dumps({"headRefOid": "b"*40, "baseRefName": "main", "state": "OPEN"})]) as gh:
            with self.assertRaisesRegex(sync.SyncError, "identity changed"):
                sync.maybe_enable_auto_merge(ROOT, 1, "a"*40)
            self.assertEqual(gh.call_count, 4)
    def test_protected_exact_pr_enables_auto_merge(self):
        with patch.object(sync, "gh", side_effect=[json.dumps({"allow_auto_merge": True, "allow_merge_commit": True}), json.dumps({"strict": True, "contexts": ["InstaDMX required CI"]}), json.dumps({"enabled": True}), json.dumps({"headRefOid": "a"*40, "baseRefName": "main", "state": "OPEN", "autoMergeRequest": None}), "ok", json.dumps({"headRefOid": "a"*40, "baseRefName": "main", "state": "OPEN", "autoMergeRequest": {"mergeMethod": "MERGE"}})]) as gh:
            result = sync.maybe_enable_auto_merge(ROOT, 1, "a"*40)
            self.assertEqual(gh.call_args_list[-2].args[-2:], ("--match-head-commit", "a"*40))
            self.assertEqual(result["status"], "AUTO_MERGE_REQUEST_VERIFIED")
            self.assertEqual(gh.call_count, 6)

if __name__ == "__main__":
    unittest.main()


class MediaFoundationTests(unittest.TestCase):
    def test_required_ci_policy_binds_actual_workflow(self):
        policy = json.loads((ROOT / "config/delivery-required-ci.json").read_text())
        self.assertEqual(policy, {"schema_version": 1, "repository": "Mikeyphw/InstaDMX", "base_branch": "main", "event": "pull_request", "release_qualification": "separate", "required_workflows": [{"name": "InstaDMX CI", "workflow_id": 436079284}]})
        workflow = (ROOT / ".github/workflows/instadmx-ci.yml").read_text()
        self.assertIn("name: InstaDMX CI\n", workflow)
        self.assertIn("name: InstaDMX required CI", workflow)

    def test_media_strings_have_unique_names(self):
        names = resource_names()
        self.assertEqual(len(names), len(set(names)))
        self.assertIn("instadmx_gallery_title", names)
        self.assertIn("instadmx_export_progress", names)


class AppearanceWiringTests(unittest.TestCase):
    def test_appearance_resources_resolve_and_are_unique(self):
        import re
        names = set(resource_names())
        editor = FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt'
        refs = set(re.findall(r'R\.string\.(idmx_[a-z_]+)', editor.read_text()))
        self.assertGreaterEqual(len(refs), 20)
        self.assertEqual(refs - names, set())

    def test_appearance_controls_are_connected_to_actual_renderers(self):
        source = ROOT / 'app/src/main/java/com/goldrift/instadm'
        self.assertIn('chatAppearance = settings.chatAppearance', (source / 'MainActivity.kt').read_text())
        self.assertIn('forkAppearanceItems(', (source / 'ui/settings/SettingsScreen.kt').read_text())
        self.assertIn('ChatAppearanceSettings(profile, appearanceRevision, onApplyAppearanceDraft)',
                      (FORK_SOURCE / 'settings/ForkSettings.kt').read_text())
        self.assertIn('LocalChatAppearance provides chatAppearance', (source / 'ui/theme/Theme.kt').read_text())
        renderer = (source / 'ui/chat/ChatScreen.kt').read_text()
        for route in ('appearanceBubbleCorners(radius, isMine, joinsAbove, joinsBelow)',
                      '.chatWallpaper(MaterialTheme.colorScheme, LocalChatAppearance.current)',
                      '.withChatFont(appearance)', 'appearance.density.joinedDp',
                      'message.canReply() && appearance.swipeReply', 'message.canReact() && appearance.doubleTapReaction'):
            self.assertIn(route, renderer)
        store = (source / 'data/SettingsStore.kt').read_text()
        self.assertIn('ForkPreferences.save(this, settings.forkSettingsSnapshot(revision))', store)
        codec = (FORK_SOURCE / 'integration/ForkPreferenceCodec.kt').read_text()
        self.assertIn('snapshot.appearance.encode()', codec)
        self.assertIn('AppearanceProfile.decode(it)', codec)


    def test_m05_preview_and_transcript_share_geometry_and_font(self):
        source = ROOT / 'app/src/main/java/com/goldrift/instadm'
        renderer = (source / 'ui/chat/ChatScreen.kt').read_text()
        editor = (FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt').read_text()
        for route in ('appearanceBubblePadding(', 'bubbleShape(', 'density.joinedDp', 'density.separatedDp', '.withChatFont(appearance)'):
            self.assertIn(route, renderer)
            self.assertIn(route, editor)
        self.assertIn('ClusterPosition.First', editor)
        self.assertIn('ClusterPosition.Last', editor)
        self.assertIn('appearanceAttachmentCorner(effectiveBubbleRadius(LocalChatThemePalette.current, LocalChatAppearance.current.bubbleRadius))', (source / 'ui/chat/LinkPreview.kt').read_text())
        self.assertIn('replyContent(reply),\n                style = MaterialTheme.typography.bodyLarge.withChatFont', renderer)
        self.assertIn('val quoteInset = padding.quoteDp.dp', renderer)
        self.assertIn('val quoteShape = quoteCardShape(', renderer)
        self.assertIn('shape = quoteShape', renderer)
        self.assertIn('radius = radius', renderer)
        self.assertIn('val roomy = appearanceAttachmentCorner(radius).dp', renderer)
        self.assertIn('transparentBubble -> if (palette.isThemed) palette.canvasSecondaryText else MaterialTheme.colorScheme.onSurface', renderer)

    def test_m05_gesture_state_is_owned_by_pointer_and_eligibility(self):
        renderer = (ROOT / 'app/src/main/java/com/goldrift/instadm/ui/chat/ChatScreen.kt').read_text()
        self.assertIn('remember(message.id, canReply, canEdit, replyThreshold, maxDrag)', renderer)
        self.assertIn('key(message.id, canReply, canEdit, replyThreshold, maxDrag)', renderer)
        self.assertIn('drag.shouldReply(replyThreshold, currentCanReply)', renderer)
        self.assertIn('if (shouldReply) currentOnReply()', renderer)
        self.assertIn('drag.shouldEdit(replyThreshold, currentCanEdit)', renderer)
        self.assertIn('if (shouldEdit) currentOnEdit()', renderer)
        self.assertIn('onDragCancel = { drag = drag.reset() }', renderer)
        self.assertIn('finally { drag = drag.reset() }', renderer)
        self.assertIn('if (currentCanDoubleTap)', renderer)
        self.assertNotIn('swipeJob', renderer)


class InboxEditorWiringTests(unittest.TestCase):
    def test_inbox_editor_routes_and_resources(self):
        import re
        source = ROOT / 'app/src/main/java/com/goldrift/instadm'
        editor = (FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt').read_text()
        inbox = (source / 'ui/inbox/InboxScreen.kt').read_text()
        names = set(resource_names())
        self.assertEqual(set(re.findall(r'R\.string\.(idmx_[a-z_]+)', editor + inbox)) - names, set())
        for route in ('AppearanceDraft.restore(encodedDraft, profile, revision)', 'InstaDMTheme(darkTheme = draft.themeMode.isDark', 'onApply(latest)', 'interactive = false', 'InboxAppearanceSettings(appearance.inbox)'):
            self.assertIn(route, editor)
        for route in ('visibleInboxRows(conversations, appearance.filterBar, unreadOnly)', 'shouldAutoLoadInbox(filtering, hasMoreConversations', 'onLoadMore = onLoadMore', 'appearance.density.minHeightDp', 'appearance.avatars', 'appearance.showPreview(typing)', 'appearance.timestamps', 'if (unread)'):
            self.assertIn(route, inbox)

class VisualEditorAuditTests(unittest.TestCase):
    def test_editor_apply_is_revision_guarded_and_import_invalidates(self):
        source = ROOT / 'app/src/main/java/com/goldrift/instadm'
        store = (source / 'data/SettingsStore.kt').read_text()
        screen = (source / 'ui/settings/SettingsScreen.kt').read_text()
        editor = (FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt').read_text()
        self.assertIn('forkSnapshot.canApply(draft)', store)
        self.assertIn('draft.canApplyTo(appearance, appearanceRevision)', (FORK_SOURCE / 'integration/ForkSettingsPort.kt').read_text())
        self.assertIn('replaceAppearance(profile)', store)
        self.assertIn('rememberForkSettingsPresentation(forkSettings)', screen)
        self.assertIn('port::applyAppearanceDraft', (FORK_SOURCE / 'settings/ForkSettings.kt').read_text())
        self.assertIn('AppearanceDraft.restore(encodedDraft, profile, revision)', editor)
        self.assertIn('enabled = session.canApply', editor)

    def test_hex_inputs_belong_to_the_single_saved_draft(self):
        editor = (FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt').read_text()
        self.assertIn('editColor(slot, it)', editor)
        self.assertIn('session.colorText(slot)', editor)
        self.assertNotIn('remember(rgb)', editor)
        self.assertNotIn('R.string.idmx_color_apply', editor)
        self.assertIn('enabled = session.isDirty', editor)

class InboxAppearanceAuditTests(unittest.TestCase):
    def test_inbox_preview_remember_import_resolves(self):
        editor = (FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt').read_text()
        self.assertIn('val samples = remember {', editor)
        self.assertIn('import androidx.compose.runtime.remember', editor.splitlines(),
                      'InboxAppearancePreview uses Compose remember; rememberSaveable is a distinct API')

    def test_empty_inbox_keeps_paging_and_manual_recovery(self):
        source = ROOT / 'app/src/main/java/com/goldrift/instadm'
        screen = (source / 'ui/inbox/InboxScreen.kt').read_text()
        state = (source / 'ui/chat/InboxState.kt').read_text()
        self.assertIn('!inboxHasOlderAction(hasMoreConversations, isLoadingMore, moreError)', screen)
        self.assertIn('onLoadMore = onLoadMore', screen)
        self.assertIn('inboxCursorAdvanced(requestedCursor, nextCursor)', state)
        self.assertIn('moreConversationsError = false', state[state.index('private fun applyInboxPage'):])

    def test_hidden_metadata_and_preview_use_shared_controls(self):
        source = ROOT / 'app/src/main/java/com/goldrift/instadm'
        screen = (source / 'ui/inbox/InboxScreen.kt').read_text()
        editor = (FORK_SOURCE / 'appearance/ChatAppearanceSettings.kt').read_text()
        self.assertIn('appearance.hasTrailingMetadata(unread, timestamp)', screen)
        self.assertIn('InboxFilterBar(', editor)
        self.assertIn('visibleInboxRows(samples', editor)
        self.assertIn('key(filtering, selectedFolder)', screen)
