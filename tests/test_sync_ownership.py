"""Behavioral ownership and review tests using actual Git histories and merge indexes."""
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from tests.test_compatibility import sync, ROOT, isolate_git

U = 'app/src/main/java/com/goldrift/instadm/'
F = 'app/src/main/java/io/github/mikeyphw/instadmx/'
SAFE = U + 'utils/Upstream.kt'
SHARED = U + 'data/SettingsStore.kt'
OLD = U + 'data/AppearanceProfile.kt'


class OwnershipTests(unittest.TestCase):
    def setUp(self):
        isolate_git(self)
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.repo = self.root / 'repo'
        self.repo.mkdir()
        self.git('init', '-q', '-b', 'main')
        self.git('config', 'user.name', 'Fixture')
        self.git('config', 'user.email', 'fixture@example.invalid')
        self.write(SAFE, 'first\n' + 'middle\n' * 12 + 'last\n')
        self.write(SHARED, 'upstream base\n')
        self.prior = self.commit('upstream base')
        self.git('branch', 'incoming')
        self.policy = (ROOT / sync.OWNERSHIP).read_bytes()
        self.write(sync.OWNERSHIP, self.policy)
        self.write(sync.PROVENANCE, json.dumps(self.provenance(self.prior, 'v1.16.0')))
        self.write(F + 'appearance/Fork.kt', 'fork implementation\n')
        self.base = self.commit('fork ownership')

    def git(self, *args, allowed=(0,)):
        p = subprocess.run(['git', '-C', str(self.repo), *args], text=True, capture_output=True)
        self.assertIn(p.returncode, allowed, (args, p.stderr))
        return p.stdout.strip()

    def write(self, name, text):
        path = self.repo / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(text if isinstance(text, bytes) else text.encode())
        return path

    def commit(self, message):
        self.git('add', '-A')
        self.git('commit', '-qm', message)
        return self.git('rev-parse', 'HEAD')

    def provenance(self, head, tag='v1.17.0'):
        return {'repository':sync.UPSTREAM, 'tag':tag, 'commit':head,
                'tree':self.git('rev-parse',head+'^{tree}')}

    def incoming(self, changes):
        self.git('checkout', '-q', 'incoming')
        for path, data in changes.items():
            if data is None:
                (self.repo / path).unlink()
            else:
                self.write(path, data)
        head = self.commit('incoming changes')
        self.git('checkout', '-q', 'main')
        return head

    def plan(self, head):
        return sync.plan_ownership(self.repo, self.base, head, 'v1.17.0')

    @staticmethod
    def row(report, path):
        return next(x for x in report['paths'] if x['path'] == path)

    def clean(self):
        self.assertEqual(self.git('rev-parse','HEAD'),self.base)
        self.assertEqual(self.git('status','--porcelain'),'')

    def test_custom_driver_is_refused_before_merge(self):
        self.write('.gitattributes', '*.kt merge=marker\n')
        self.write(SAFE, 'fork edit\n')
        self.base = self.commit('fork modification')
        incoming = self.incoming({SAFE: 'upstream edit\n'})
        marker = self.root / 'driver-ran'
        self.git('config', 'merge.marker.driver', 'touch ' + str(marker))
        with self.assertRaisesRegex(sync.SyncError, 'drivers refused'):
            sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0')
        self.assertFalse(marker.exists())
        self.clean()

    def test_inherited_git_configuration_overrides_refused(self):
        incoming = self.incoming({SAFE: 'new upstream\n'})
        for env in ({'GIT_INDEX_FILE': str(self.root/'foreign-index')},
                    {'GIT_CONFIG_COUNT': '1', 'GIT_CONFIG_KEY_0': 'merge.marker.driver', 'GIT_CONFIG_VALUE_0': 'false'}):
            with self.subTest(env=env), patch.dict(os.environ, env):
                with self.assertRaisesRegex(sync.SyncError, 'overrides refused'):
                    sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0')
        self.clean()

    def test_filter_refused_before_status_and_worktree(self):
        incoming = self.incoming({SAFE: 'new upstream\n'})
        marker = self.root/'filter-ran'
        self.write('.gitattributes', '*.kt filter=marker\n')
        self.base = self.commit('attributes in fork')
        self.git('config', 'filter.marker.clean', 'touch ' + str(marker) + '; cat')
        with self.assertRaisesRegex(sync.SyncError, 'drivers refused'):
            sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0')
        self.assertFalse(marker.exists())
        self.git('config', '--unset', 'filter.marker.clean')
        self.clean()

    def test_policy_inventory_explains_precedence_and_retired_paths(self):
        incoming = self.incoming({OLD: 'reintroduced\n', SHARED: 'shared change\n'})
        report = self.plan(incoming)
        audit = report['ownership_audit']
        self.assertIn(OLD, audit['absent_explicit_paths']['fork'])
        row = self.row(report, OLD)
        self.assertEqual(row['owner'], 'fork')
        self.assertIn('upstream', row['matched_owners'])
        self.assertIn('fork', row['matched_owners'])
        self.assertEqual(self.row(report, SHARED)['owner'], 'integration')

    def test_clean_candidate_retains_fork_and_exact_upstream_postimage(self):
        incoming = self.incoming({SAFE:'upstream improvement\n'})
        report = self.plan(incoming)
        self.assertFalse(report['review_required'])
        self.assertEqual(report['policy_sha256'],hashlib.sha256(self.policy).hexdigest())
        self.assertEqual(self.row(report, SAFE)['decision'],'UPSTREAM_ONLY')
        self.assertEqual(self.row(report,F+'appearance/Fork.kt')['decision'],'KEEP_FORK')
        head = sync.prepare_merge(self.repo,self.base,incoming,'v1.17.0',report=report)
        sync.candidate_review(self.repo,report,head)
        self.assertFalse(report['review_required'])
        self.assertEqual(self.git('show','-s','--format=%P',head).split(),[self.base,incoming])
        self.assertEqual((self.repo/SAFE).read_text(),'upstream improvement\n')
        self.assertEqual((self.repo/F/'appearance/Fork.kt').read_text(),'fork implementation\n')
        self.assertTrue(next(x for x in report['result_changes'] if x['path']==SAFE)['matches_upstream'])

    def test_clean_overlapping_edit_still_requires_review(self):
        self.write(SAFE,'fork first\n'+'middle\n'*12+'last\n')
        self.base = self.commit('fork edit')
        incoming = self.incoming({SAFE:'first\n'+'middle\n'*12+'upstream last\n'})
        report = self.plan(incoming)
        self.assertIn('BOTH_CHANGED',self.row(report,SAFE)['reasons'])
        head=sync.prepare_merge(self.repo,self.base,incoming,'v1.17.0',report=report)
        sync.candidate_review(self.repo,report,head)
        self.assertTrue(report['review_required'])
        self.assertEqual(report['conflicts'],[])
        self.assertIn('fork first',(self.repo/SAFE).read_text())
        self.assertIn('upstream last',(self.repo/SAFE).read_text())

    def test_review_of_shared_retired_unknown_and_protected_paths(self):
        changes={SHARED:'new shared\n', OLD:'reintroduced\n', F+'media/New.kt':'collision\n',
                 'unknown.txt':'unknown\n','.github/workflows/new.yml':'name: external\n',
                 'go-core/go.mod':'module example\n','docs/new.md':'safe docs\n'}
        incoming=self.incoming(changes);report=self.plan(incoming)
        expected={SHARED:'integration',OLD:'fork',F+'media/New.kt':'fork','unknown.txt':'unknown',
                  '.github/workflows/new.yml':'protected','go-core/go.mod':'protected','docs/new.md':'upstream'}
        for name,owner in expected.items():
            with self.subTest(name=name):
                row=self.row(report,name);self.assertEqual(row['owner'],owner)
                self.assertEqual(row['decision'],'UPSTREAM_ONLY' if owner=='upstream' else 'REVIEW')
        self.assertTrue(report['review_required'])

    def test_incoming_manifest_cannot_relax_base_policy(self):
        altered=json.loads(self.policy);altered['integration_paths']=[]
        incoming=self.incoming({sync.OWNERSHIP:json.dumps(altered),SHARED:'changed\n'})
        report=self.plan(incoming)
        self.assertEqual(self.row(report,SHARED)['owner'],'integration')
        self.assertEqual(self.row(report,sync.OWNERSHIP)['owner'],'protected')
        self.assertTrue(report['review_required'])
        self.assertEqual(report['policy_sha256'],hashlib.sha256(self.policy).hexdigest())

    def test_missing_and_malformed_policy_refused(self):
        for raw in (b'{"schema":"x","schema":"y"}', b'{}', None):
            with self.subTest(raw=raw):
                self.git('checkout','--detach',self.base)
                if raw is None:(self.repo/sync.OWNERSHIP).unlink()
                else:self.write(sync.OWNERSHIP,raw)
                bad=self.commit('invalid policy')
                with self.assertRaises(sync.SyncError):sync.ownership_policy(self.repo,bad)
                self.git('checkout','main')
        self.clean()

    def test_rename_endpoints_and_deletion_are_not_auto_admitted(self):
        incoming=self.incoming({SAFE:None,U+'utils/Renamed.kt':'first\n'+'middle\n'*12+'last\n'})
        report=self.plan(incoming)
        self.assertIn('DELETION_OR_RENAME',self.row(report,SAFE)['reasons'])
        self.assertEqual(self.row(report,U+'utils/Renamed.kt')['upstream']['status'],'A')
        self.assertTrue(report['review_required'])

    def test_symlink_and_executable_changes_require_review_before_checkout(self):
        self.git('checkout','incoming')
        symlink=self.repo/U/'utils/Bad.kt';symlink.symlink_to('/etc/passwd')
        self.write(U+'utils/Executable.kt','executable text\n').chmod(0o755)
        self.write('.gitattributes','*.kt merge=ours\n')
        incoming=self.commit('unsafe types');self.git('checkout','main')
        report=self.plan(incoming)
        for path in (U+'utils/Bad.kt', U+'utils/Executable.kt','.gitattributes'):
            self.assertTrue(self.row(report,path)['unsafe_checkout'])
        self.assertTrue(report['unsafe_checkout']);self.clean()

    def test_conflict_stage_evidence_and_abort(self):
        self.write(SAFE,'fork conflict\n');self.base=self.commit('fork conflict')
        incoming=self.incoming({SAFE:'upstream conflict\n'});report=self.plan(incoming)
        with self.assertRaisesRegex(sync.SyncError,'conflict'):
            sync.prepare_merge(self.repo,self.base,incoming,'v1.17.0',report=report)
        row=report['conflicts'][0];self.assertEqual(row['path'],SAFE)
        self.assertEqual(set(row['stages']),{'1','2','3'})
        for stage,sha in [('1',self.prior),('2',self.base),('3',incoming)]:
            self.assertEqual(row['stages'][stage]['blob'],self.git('rev-parse',sha+':'+SAFE))
        self.clean()

    def test_fork_owned_add_add_keeps_exact_fork_blob(self):
        path = F + 'appearance/Fork.kt'
        incoming = self.incoming({path: 'upstream collision\n'})
        report = self.plan(incoming)
        head = sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0', report=report)
        sync.candidate_review(self.repo, report, head)
        self.assertEqual((self.repo / path).read_text(), 'fork implementation\n')
        self.assertEqual(report['conflicts'], [])
        self.assertEqual(report['auto_resolutions'][0]['strategy'], 'KEEP_FORK_OWNED')
        self.assertFalse(report['review_required'])

    def test_additive_kotlin_import_conflict_combines_both_sides(self):
        path = SHARED
        prefix = 'package fixture\n\n'
        body = '\nfun value() = 1\n'
        self.write(path, prefix + 'import fixture.A\n' + body)
        self.prior = self.commit('common import base')
        self.git('branch', '-f', 'incoming', self.prior)
        self.write(sync.PROVENANCE, json.dumps(self.provenance(self.prior, 'v1.16.0')))
        self.write(path, prefix + 'import fixture.A\nimport fixture.B\n' + body)
        self.base = self.commit('fork import')
        incoming = self.incoming({path: prefix + 'import fixture.A\nimport fixture.C\n' + body})
        report = self.plan(incoming)
        head = sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0', report=report)
        sync.candidate_review(self.repo, report, head)
        self.assertEqual((self.repo / path).read_text(),
                         prefix + 'import fixture.A\nimport fixture.B\nimport fixture.C\n' + body)
        self.assertEqual(report['auto_resolutions'][0]['strategy'], 'ADDITIVE_KOTLIN_IMPORTS')
        self.assertFalse(report['review_required'])

    def test_mixed_conflicts_retain_evidence_and_abort(self):
        fork_path = F + 'appearance/Fork.kt'
        self.write(SHARED, 'fork behavior\n')
        self.base = self.commit('fork behavior')
        incoming = self.incoming({fork_path: 'upstream collision\n', SHARED: 'upstream behavior\n'})
        report = self.plan(incoming)
        with self.assertRaisesRegex(sync.SyncError, 'conflict'):
            sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0', report=report)
        self.assertEqual([row['path'] for row in report['auto_resolutions']], [fork_path])
        self.assertEqual([row['path'] for row in report['conflicts']], [SHARED])
        self.assertTrue(report['review_required'])
        self.clean()

    def test_import_collision_and_body_changes_remain_unresolved(self):
        base = b'package fixture\n\nimport fixture.A\n\nfun value() = 1\n'
        fork = base.replace(b'import fixture.A\n', b'import fixture.A\nimport fork.B\n')
        incoming = base.replace(b'import fixture.A\n', b'import fixture.A\nimport upstream.B\n')
        self.assertIsNone(sync.additive_kotlin_imports(base, fork, incoming))
        incoming = incoming.replace(b'upstream.B', b'upstream.C').replace(b'value() = 1', b'value() = 2')
        self.assertIsNone(sync.additive_kotlin_imports(base, fork, incoming))
        self.assertIsNone(sync.additive_kotlin_imports(base, fork, base.replace(b'fixture.A', b'upstream.C')))

    def test_protected_add_add_is_not_automatically_resolved(self):
        path = '.github/workflows/ci.yml'
        self.write(path, 'fork workflow\n')
        self.base = self.commit('fork workflow')
        incoming = self.incoming({path: 'upstream workflow\n'})
        report = self.plan(incoming)
        with self.assertRaisesRegex(sync.SyncError, 'conflict'):
            sync.prepare_merge(self.repo, self.base, incoming, 'v1.17.0', report=report)
        self.assertEqual(report['auto_resolutions'], [])
        self.assertEqual(report['conflicts'][0]['owner'], 'protected')
        self.clean()

    def test_delete_modify_conflict_preserves_missing_stage(self):
        self.write(SAFE,'fork edit\n');self.base=self.commit('fork edit')
        incoming=self.incoming({SAFE:None});report=self.plan(incoming)
        with self.assertRaisesRegex(sync.SyncError,'conflict'):
            sync.prepare_merge(self.repo,self.base,incoming,'v1.17.0',report=report)
        self.assertEqual(set(report['conflicts'][0]['stages']),{'1','2'});self.clean()

    def test_manual_resolution_is_inspected_not_authorized(self):
        self.write(SAFE,'fork conflict\n');self.base=self.commit('fork conflict')
        incoming=self.incoming({SAFE:'upstream conflict\n'})
        self.git('merge','--no-ff','--no-commit',incoming,allowed=(1,))
        self.write(SAFE,'reviewer combined both changes\n')
        self.write(sync.PROVENANCE,json.dumps(self.provenance(incoming)))
        head=self.commit('reviewed merge');tree=self.git('rev-parse','HEAD^{tree}')
        report=sync.inspect_reviewed_merge(self.repo,self.base,incoming,'v1.17.0',head,tree)
        self.assertEqual(report['status'],'REVIEWED_TREE_INSPECTED')
        self.assertFalse(report['publication_authorized']);self.assertTrue(report['review_required'])
        self.assertEqual(report['tree'],tree)
        self.assertEqual(self.git('rev-parse','HEAD'),head)
        with self.assertRaisesRegex(sync.SyncError,'tree'):
            sync.inspect_reviewed_merge(self.repo,self.base,incoming,'v1.17.0',head,'0'*40)
        with self.assertRaisesRegex(sync.SyncError,'ancestry'):
            sync.inspect_reviewed_merge(self.repo,self.base,incoming,'v1.17.0',incoming,self.git('rev-parse',incoming+'^{tree}'))

    def test_candidate_extra_edit_forces_review(self):
        incoming=self.incoming({SAFE:'upstream change\n'});report=self.plan(incoming)
        sync.prepare_merge(self.repo,self.base,incoming,'v1.17.0')
        self.write(F+'appearance/Fork.kt','unexpected fork change\n');self.git('add','-A');self.git('commit','--amend','--no-edit')
        head=self.git('rev-parse','HEAD');sync.candidate_review(self.repo,report,head)
        self.assertTrue(report['review_required'])
        self.assertEqual(next(x for x in report['result_changes'] if x['path']==F+'appearance/Fork.kt')['review_reason'],'UNEXPECTED_POSTIMAGE')

    def test_review_report_is_exclusive_and_never_follows_link(self):
        incoming=self.incoming({SAFE:'changed\n'});report=self.plan(incoming)
        path=self.root/'review.json'
        with contextlib.redirect_stdout(io.StringIO()) as out:sync.emit_review(report,path)
        self.assertEqual(json.loads(out.getvalue()),report);self.assertEqual(json.loads(path.read_text()),report)
        with self.assertRaises(FileExistsError):sync.emit_review(report,path)
        link=self.root/'link.json';link.symlink_to(path)
        with self.assertRaises(OSError):sync.emit_review({},link)
        self.assertEqual(json.loads(path.read_text()),report)

    def test_interrupted_receipt_checkpoint_retains_previous_complete_bytes(self):
        path = self.root/'journal.json'
        report = {'stage': 'before_write', 'status': 'IN_PROGRESS', 'complete': False, 'remote_actions': []}
        with contextlib.redirect_stdout(io.StringIO()):
            with sync.ReviewReceipt(path, report) as receipt:
                original = path.read_bytes()
                with patch.object(sync.os, 'replace', side_effect=OSError('fixture interruption')):
                    with self.assertRaises(OSError):
                        receipt.stage('next_stage')
                self.assertEqual(path.read_bytes(), original)
                self.assertFalse(list(self.root.glob('.instadmx-receipt-*')))
                receipt.stage('reconciled')
                self.assertEqual(json.loads(path.read_text())['stage'], 'reconciled')
        self.assertTrue(json.loads(path.read_text())['complete'])

    def test_admin_protection_required_for_automatic_merge(self):
        for admin in ({'enabled':False},sync.SyncError('denied')):
            responses=[json.dumps({'allow_auto_merge':True,'allow_merge_commit':True}),json.dumps({'strict':True,'contexts':['InstaDMX required CI']}),json.dumps(admin) if isinstance(admin,dict) else admin]
            with patch.object(sync,'gh',side_effect=responses) as gh:
                sync.maybe_enable_auto_merge(self.repo,1,'a'*40)
                self.assertEqual(gh.call_count,3)


if __name__ == '__main__':
    unittest.main()
