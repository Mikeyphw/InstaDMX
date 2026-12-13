"""M14 exercises real Git histories and the hosted no-publication boundary."""
import json
import hashlib
import os
from pathlib import Path
import tempfile
import subprocess
import sys
import unittest
from unittest.mock import patch

from tests import test_sync_ownership as ownership
from tests.test_sync_ownership import SAFE, SHARED
from tests.test_compatibility import ROOT
sys.path.insert(0, str(ROOT / 'scripts'))
import instadmx_main_compat as main


class MainCompatibilityTests(unittest.TestCase):
    def setUp(self):
        # These synthetic histories must not inherit Git filters, aliases,
        # config includes or repository redirections from the host/CI runner.
        # Keep this isolation test-local: production still refuses custom
        # drivers and filters, including those configured in the fixture repo.
        env = {key: value for key, value in os.environ.items()
               if not key.startswith('GIT_')}
        env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull,
                   GIT_NO_REPLACE_OBJECTS='1', GIT_TERMINAL_PROMPT='0')
        isolation = patch.dict(os.environ, env, clear=True)
        isolation.start()
        self.addCleanup(isolation.stop)
        self.fixture = ownership.OwnershipTests()
        self.fixture.setUp()
        self.addCleanup(self.fixture.doCleanups)
        self.repo = self.fixture.repo
        self.base = self.fixture.base
        self.prior = self.fixture.prior
        self.git = self.fixture.git
        self.incoming = self.fixture.incoming
        self.write = self.fixture.write
        self.commit = self.fixture.commit

    def snapshot(self):
        return (self.git('show-ref'), self.git('rev-parse', 'HEAD'),
                self.git('status', '--porcelain'),
                (self.repo / main.sync.PROVENANCE).read_bytes(),
                self.git('ls-files', '--stage'))

    def rehearsal(self, head):
        before = self.snapshot()
        report = main.rehearse(self.repo, self.base, head)
        self.assertEqual(before, self.snapshot())
        self.assertFalse(report['publication_authorized'])
        return report

    def test_clean_main_candidate_preserves_stable_provenance(self):
        head = self.incoming({SAFE: 'upstream improvement\n'})
        report = self.rehearsal(head)
        self.assertEqual(report['status'], 'BUILD_ELIGIBLE')
        self.assertEqual(report['stable_tag'], 'v1.16.0')
        self.assertNotIn('tag', report)
        self.assertEqual(report['stable_provenance']['commit'], self.prior)
        self.assertEqual(self.git('show', report['tree']+':'+SAFE), 'upstream improvement')
        before = self.snapshot()
        dest = self.fixture.root / 'candidate'
        main.prepare_candidate(self.repo, report, dest)
        self.assertEqual(before, self.snapshot())
        self.assertEqual(self.git('show', '-s', '--format=%P', report['candidate']).split(), [self.base, head])
        self.assertEqual((dest/main.sync.PROVENANCE).read_bytes(), (self.repo/main.sync.PROVENANCE).read_bytes())
        self.assertTrue(report['build_eligible'])
        self.git('worktree', 'remove', str(dest))

    def test_clean_sensitive_change_is_not_built(self):
        report = self.rehearsal(self.incoming({SHARED:'modified shared\n'}))
        self.assertEqual(report['status'], 'CLEAN_REVIEW_REQUIRED')
        self.assertFalse(report['build_eligible'])
        with self.assertRaises(main.sync.SyncError):
            main.prepare_candidate(self.repo, report, self.fixture.root/'blocked')

    def owner_env(self, report):
        return dict(GITHUB_EVENT_NAME='workflow_dispatch', GITHUB_ACTOR=main.REVIEW_OWNER,
                    GITHUB_TRIGGERING_ACTOR=main.REVIEW_OWNER, GITHUB_REPOSITORY=main.sync.REPO,
                    GITHUB_REF=main.sync.MAIN_REF,
                    **{'REVIEW_'+key.upper(): report['review_binding'][key] for key in main.REVIEW_FIELDS})

    def test_reviewed_clean_candidate_binds_exact_tree_and_preserves_checkout(self):
        head = self.incoming({SHARED:'reviewed shared change\n', SAFE:'upstream change\n'})
        original = self.rehearsal(head)
        self.assertEqual(original['status'], 'CLEAN_REVIEW_REQUIRED')
        binding = original['review_binding']
        self.assertTrue(binding['eligible'])
        self.assertEqual(binding['fingerprint'], main.rehearse(self.repo,self.base,head)['review_binding']['fingerprint'])
        expected = dict(binding); fingerprint = expected.pop('fingerprint')
        self.assertEqual(main.digest_report(dict(original, review_binding=expected)), fingerprint)
        approval = main.review_request(self.owner_env(original))
        reviewed = main.approve_review(original, approval)
        self.assertFalse(original['build_eligible'])
        self.assertTrue(reviewed['build_eligible'])
        self.assertEqual(reviewed['review_approval']['scope'], 'experimental-build-only')
        before = self.snapshot()
        dest = self.fixture.root/'approved'
        main.prepare_candidate(self.repo, reviewed, dest)
        self.assertEqual(before,self.snapshot())
        self.assertEqual(self.git('show','-s','--format=%P',reviewed['candidate']).split(),[self.base,head])
        self.assertEqual(self.git('rev-parse',reviewed['candidate']+'^{tree}'),binding['tree'])
        self.assertEqual((dest/SHARED).read_text(),'reviewed shared change\n')
        self.assertEqual((dest/main.sync.PROVENANCE).read_bytes(),(self.repo/main.sync.PROVENANCE).read_bytes())
        self.assertFalse(reviewed['publication_authorized'])
        self.git('worktree','remove',str(dest))

    def test_review_requires_owner_manual_dispatch_and_complete_inputs(self):
        report = self.rehearsal(self.incoming({SHARED:'review me\n'}))
        good = self.owner_env(report)
        self.assertIsNone(main.review_request({}))
        for changes in ({'GITHUB_EVENT_NAME':'schedule'}, {'GITHUB_EVENT_NAME':'push'},
                        {'GITHUB_ACTOR':'someone-else'}, {'GITHUB_TRIGGERING_ACTOR':'someone-else'},
                        {'GITHUB_REPOSITORY':'elsewhere/fork'}, {'GITHUB_REF':'refs/heads/feature'},
                        {'REVIEW_TREE':''}, {'REVIEW_BASE':'main'}, {'REVIEW_FINGERPRINT':'$(false)'}):
            with self.subTest(changes=changes), self.assertRaises(main.sync.SyncError) as exc:
                main.review_request(dict(good, **changes))
            self.assertEqual(exc.exception.status,'REVIEW_APPROVAL_REFUSED')

    def test_stale_or_forged_approval_cannot_prepare_candidate(self):
        report = self.rehearsal(self.incoming({SHARED:'new\n'}))
        approval = main.review_request(self.owner_env(report))
        for key in main.REVIEW_FIELDS:
            with self.subTest(key=key), self.assertRaises(main.sync.SyncError):
                main.approve_review(report,dict(approval,**{key:'f'*(64 if key=='fingerprint' else 40)}))
        altered = main.approve_review(report,approval)
        altered['policy_sha256'] = 'e'*64
        dest = self.fixture.root/'forged-approved'
        with self.assertRaises(main.sync.SyncError):
            main.prepare_candidate(self.repo,altered,dest)
        self.assertFalse(dest.exists())
        newer = self.incoming({SHARED:'changed after approval\n'})
        before = self.snapshot()
        with self.assertRaises(main.sync.SyncError):
            main.approve_review(main.rehearse(self.repo,self.base,newer),approval)
        self.assertEqual(before,self.snapshot())

    def test_review_cannot_override_provenance_or_control_changes(self):
        for path, value in ((main.sync.PROVENANCE,'{}\n'),
                            (main.sync.OWNERSHIP,'{}\n'),
                            ('.github/workflows/added.yml','name: no\n'),
                            ('scripts/instadmx_compat.py','raise SystemExit(0)\n')):
            with self.subTest(path=path):
                report = self.rehearsal(self.incoming({path:value}))
                # Real fixture may produce a conflict on fork-added metadata;
                # both a conflict and a clean control delta must be refused.
                if report['status']=='CLEAN_REVIEW_REQUIRED':
                    self.assertFalse(report['review_binding']['eligible'])
                    self.assertTrue(report['review_binding']['blockers'])
                    approval=main.review_request(self.owner_env(report))
                else:
                    self.assertIn(report['status'],('CONFLICT_REVIEW_REQUIRED','UNSAFE_REVIEW_REQUIRED'))
                    approval=dict(base=self.base, upstream=report['upstream'], tree='a'*40, fingerprint='b'*64, actor=main.REVIEW_OWNER,scope='experimental-build-only')
                with self.assertRaises(main.sync.SyncError):
                    main.approve_review(report,approval)

    def test_review_cannot_override_conflicts_or_git_metadata(self):
        self.write(SAFE,'fork change\n'); self.base=self.commit('fork modification')
        for incoming in ({SAFE:'conflict\n'}, {'.gitattributes':'* merge=evil\n'}):
            report=self.rehearsal(self.incoming(incoming))
            self.assertIn(report['status'],('CONFLICT_REVIEW_REQUIRED','UNSAFE_REVIEW_REQUIRED'))
            self.assertNotIn('review_binding',report)
            with self.assertRaises(main.sync.SyncError):
                main.approve_review(report,dict(base=self.base,upstream=report['upstream'],tree='a'*40,fingerprint='b'*64,actor=main.REVIEW_OWNER,scope='experimental-build-only'))

    def test_hosted_review_cli_build_dispatch_and_receipt_binding(self):
        upstream=self.incoming({SHARED:'reviewed\n'})
        report=self.rehearsal(upstream)
        root=self.fixture.root; receipt=root/'hosted-reviewed.json'; dest=root/'reviewed'; output=root/'workflow-output'
        before=self.snapshot()
        argv=['compat','--hosted','--repo',str(self.repo),'--report',str(receipt),'--candidate',str(dest)]
        env=dict(self.owner_env(report),GITHUB_OUTPUT=str(output))
        with patch.dict(os.environ,env), patch.object(sys,'argv',argv), patch.object(main,'hosted_pins',return_value=(self.base,upstream)), patch.object(main,'remote_commit',side_effect=[upstream,self.base]):
            self.assertEqual(main.main(),0)
        raw=receipt.read_bytes(); final=json.loads(raw); outputs=dict(line.split('=',1) for line in output.read_text().splitlines())
        self.assertTrue(final['complete']); self.assertEqual(final['result'],'COMPLETE')
        self.assertEqual(outputs,{'build':'true','candidate':final['candidate'],'report_sha256':hashlib.sha256(raw).hexdigest()})
        self.assertEqual(final['review_approval'],main.review_request(env)); self.assertEqual(before,self.snapshot())
        self.assertFalse(final['publication_authorized']); self.assertEqual(final['remote_actions'],[])
        steps={'OUTCOME_'+name.upper():'success' for name,_ in main.BUILD_STEPS}
        outcome_env=dict(steps,CANDIDATE_SHA=final['candidate'],REHEARSAL_OUTCOME='success',REHEARSAL_REPORT_SHA256=outputs['report_sha256'])
        with patch.dict(os.environ,outcome_env):
            outcome=root/'verified-outcome.json';self.assertEqual(main.record_build_outcome(receipt,outcome),0)
            row=json.loads(outcome.read_text());self.assertEqual(row['status'],'BUILD_PASSED');self.assertEqual(row['review_approval'],final['review_approval']); self.assertFalse(row['publication_authorized'])
            receipt.write_bytes(raw+b' ')
            bad=root/'tampered-outcome.json';self.assertEqual(main.record_build_outcome(receipt,bad),2)
            self.assertEqual(json.loads(bad.read_text())['status'],'EVIDENCE_UNVERIFIED')
        self.git('worktree','remove',str(dest))

    def test_hosted_stale_approval_refuses_without_checkout_or_output(self):
        upstream=self.incoming({SHARED:'reviewed\n'}); report=self.rehearsal(upstream)
        root=self.fixture.root; receipt=root/'stale.json'; dest=root/'no-checkout'; output=root/'no-output'
        before=self.snapshot()
        argv=['compat','--hosted','--repo',str(self.repo),'--report',str(receipt),'--candidate',str(dest)]
        env=dict(self.owner_env(report),REVIEW_FINGERPRINT='f'*64,GITHUB_OUTPUT=str(output))
        with patch.dict(os.environ,env), patch.object(sys,'argv',argv),patch.object(main,'hosted_pins',return_value=(self.base,upstream)):
            self.assertEqual(main.main(),2)
        final=json.loads(receipt.read_text());self.assertEqual(final['status'],'REVIEW_APPROVAL_REFUSED')
        self.assertTrue(final['complete']);self.assertFalse(final['build_eligible']);self.assertIsNone(final['candidate'])
        self.assertFalse(dest.exists());self.assertFalse(output.exists());self.assertEqual(before,self.snapshot())

    def test_conflict_stage_objects_retained_without_checkout(self):
        self.write(SAFE, 'fork change\n')
        self.base = self.commit('fork modification')
        head = self.incoming({SAFE:'different upstream\n'})
        r = self.rehearsal(head)
        self.assertEqual(r['status'], 'CONFLICT_REVIEW_REQUIRED')
        self.assertIsNone(r['tree'])
        self.assertEqual(r['conflicts'][0]['path'], SAFE)
        self.assertEqual(set(r['conflicts'][0]['stages']), {'1','2','3'})
        for stage, commit in (('1',self.prior),('2',self.base),('3',head)):
            self.assertEqual(r['conflicts'][0]['stages'][stage]['blob'],self.git('rev-parse',commit+':'+SAFE))

    def test_unsafe_git_metadata_never_reaches_merge_tree(self):
        head = self.incoming({'.gitattributes':'* merge=evil\n'})
        with patch.object(main,'merge_tree',side_effect=AssertionError('must not execute')):
            self.assertEqual(self.rehearsal(head)['status'],'UNSAFE_REVIEW_REQUIRED')

    def test_already_integrated_and_dirty_or_rewritten_refusals(self):
        self.assertEqual(self.rehearsal(self.prior)['status'],'ALREADY_INTEGRATED')
        self.write('dirty.txt','not committed')
        with self.assertRaisesRegex(main.sync.SyncError,'clean base'):
            main.rehearse(self.repo,self.base,self.prior)
        (self.repo/'dirty.txt').unlink()
        self.git('checkout','--orphan','rewritten')
        self.git('rm','-rf','.')
        self.write('new','no ancestry')
        head=self.commit('unrelated')
        self.git('checkout','main')
        with self.assertRaisesRegex(main.sync.SyncError,'rewrote stable'):
            main.rehearse(self.repo,self.base,head)

    def test_custom_driver_refused(self):
        head=self.incoming({SAFE:'new\n'})
        self.git('config','merge.evil.driver','false')
        with self.assertRaisesRegex(main.sync.SyncError,'drivers refused'):
            main.rehearse(self.repo,self.base,head)

    def test_local_checkout_filters_refused(self):
        head = self.incoming({SAFE: 'new\n'})
        for setting in ('clean', 'smudge', 'process'):
            with self.subTest(setting=setting):
                key = 'filter.fixture.' + setting
                self.git('config', key, 'false')
                try:
                    with patch.object(main, 'merge_tree', side_effect=AssertionError('must not execute')):
                        with self.assertRaisesRegex(main.sync.SyncError, 'drivers refused'):
                            main.rehearse(self.repo, self.base, head)
                finally:
                    self.git('config', '--unset', key)

    def test_hosted_inherited_git_config_isolated_in_fixture(self):
        # Reproduce the actual hosted failure with Git LFS-style config, plus
        # command-scope config inherited through GIT_CONFIG_COUNT. Run a real
        # child test, so fixture isolation must reach subprocess Git and CLI.
        with tempfile.TemporaryDirectory() as directory:
            config = Path(directory) / 'gitconfig'
            config.write_text('[filter "lfs"]\n'
                              '\tclean = git-lfs clean -- %f\n'
                              '\tsmudge = git-lfs smudge -- %f\n'
                              '\tprocess = git-lfs filter-process\n'
                              '\trequired = true\n')
            env = dict(os.environ, GIT_CONFIG_GLOBAL=str(config),
                       GIT_CONFIG_COUNT='1', GIT_CONFIG_KEY_0='merge.fixture.driver',
                       GIT_CONFIG_VALUE_0='false')
            observed = subprocess.run(['git', 'config', '--get-regexp',
                                       r'^(merge\..*\.driver|filter\..*\.(smudge|clean|process))$'],
                                      cwd=self.repo, env=env, capture_output=True,
                                      text=True, check=True)
            self.assertIn('filter.lfs.process', observed.stdout)
            self.assertIn('merge.fixture.driver', observed.stdout)
            before = config.read_bytes()
            cases = ('test_clean_main_candidate_preserves_stable_provenance',
                     'test_local_cli_reports_review_nonzero_and_refuses_overwrite',
                     'test_custom_driver_refused', 'test_local_checkout_filters_refused',
                     'test_hosted_credentials_and_ref_moves_refused')
            child = subprocess.run([sys.executable, '-B', '-m', 'unittest',
                                    *('tests.test_main_compatibility.MainCompatibilityTests.' + case
                                      for case in cases)], cwd=ROOT, env=env,
                                   capture_output=True, text=True, timeout=60)
            self.assertEqual(child.returncode, 0, child.stdout + child.stderr)
            self.assertIn('Ran 5 tests', child.stderr)
            self.assertEqual(config.read_bytes(), before)

    def test_early_cli_failure_retains_structured_evidence(self):
        report = self.fixture.root / 'refusal.json'
        p = subprocess.run([sys.executable, '-B', str(ROOT/'scripts/instadmx_main_compat.py'),
                            '--repo', str(self.repo), '--base', 'invalid-secret-fixture',
                            '--upstream', self.prior, '--report', str(report)], capture_output=True, text=True)
        self.assertEqual(p.returncode, 2)
        row = json.loads(report.read_text())
        self.assertEqual(row['status'], 'PREFLIGHT_REFUSED')
        self.assertEqual(row['stage'], 'rehearsal')
        self.assertFalse(row['publication_authorized'])
        self.assertFalse(row['build_eligible'])
        self.assertNotIn('invalid-secret-fixture', report.read_text())

    def test_local_cli_reports_review_nonzero_and_refuses_overwrite(self):
        head=self.incoming({SHARED:'new\n'})
        report=self.fixture.root/'report.json'
        args=[sys.executable,'-B',str(ROOT/'scripts/instadmx_main_compat.py'),'--repo',str(self.repo),'--base',self.base,'--upstream',head,'--report',str(report)]
        p=subprocess.run(args,capture_output=True,text=True)
        self.assertEqual(p.returncode,3,p.stderr)
        raw=report.read_bytes()
        self.assertEqual(json.loads(raw)['status'],'CLEAN_REVIEW_REQUIRED')
        self.assertEqual(subprocess.run(args,capture_output=True).returncode,2)
        self.assertEqual(raw,report.read_bytes())

    def test_hosted_credentials_and_ref_moves_refused(self):
        head=self.incoming({SAFE:'new\n'})
        # Keep the synthetic hosted environment credential-minimal, but do not
        # discard the outer fixture's Git isolation when clear=True is used.
        env = {key: os.environ[key] for key in ('GIT_CONFIG_NOSYSTEM',
               'GIT_CONFIG_GLOBAL', 'GIT_NO_REPLACE_OBJECTS', 'GIT_TERMINAL_PROMPT')}
        env.update(GITHUB_REPOSITORY=main.sync.REPO, GITHUB_REF=main.sync.MAIN_REF,
                   GITHUB_SHA=self.base, GH_TOKEN='read-fixture')
        ids=[json.dumps({'id':main.sync.FORK_ID,'parent':{'id':main.sync.UPSTREAM_ID},'default_branch':'main'}),json.dumps({'id':main.sync.UPSTREAM_ID,'default_branch':'main'})]
        with patch.dict(os.environ,env,clear=True),patch.object(main.sync,'gh',side_effect=ids),patch.object(main.sync,'verify_origin'),patch.object(main,'remote_commit',side_effect=[self.base,head,'f'*40]),patch.object(main.sync,'git',wraps=main.sync.git) as g:
            # Substitute only remote transport; all local Git reads are real.
            def run(cwd,*args):
                if args[:2]==('ls-remote','--get-url'):return main.UPSTREAM_URL
                if args[0]=='fetch':return ''
                return self.git(*args)
            g.side_effect=run
            with self.assertRaisesRegex(main.sync.SyncError,'moved during fetch'):
                main.hosted_pins(self.repo)
            self.assertTrue(any('--no-write-fetch-head' in c.args for c in g.call_args_list))
        with patch.dict(os.environ,dict(env,INSTADMX_MIRROR_TOKEN='write'),clear=True):
            with self.assertRaisesRegex(main.sync.SyncError,'Mirror credential'):
                main.hosted_pins(self.repo)

    def test_altered_eligible_report_refused(self):
        report=self.rehearsal(self.incoming({SAFE:'new\n'}))
        report['tree']=self.git('rev-parse',self.base+'^{tree}')
        with self.assertRaisesRegex(main.sync.SyncError,'report changed'):
            main.prepare_candidate(self.repo,report,self.fixture.root/'forged')
        self.assertFalse((self.fixture.root/'forged').exists())

    def test_build_outcome_distinguishes_review_build_and_infrastructure(self):
        report = {'schema': main.SCHEMA, 'complete': True, 'publication_authorized': False,
                  'status': 'BUILD_ELIGIBLE', 'build_eligible': True, 'candidate': 'a'*40,
                  'base': 'b'*40, 'upstream': 'c'*40, 'tree': 'd'*40}
        steps = {name: 'success' for name, _ in main.BUILD_STEPS}
        for changed, expected in (({}, 'BUILD_PASSED'), ({'setup_jdk': 'failure'}, 'BUILD_INFRASTRUCTURE_FAILURE'),
                                  ({'android_build': 'failure'}, 'BUILD_FAILED'), ({'go_checks': 'cancelled'}, 'BUILD_NOT_COMPLETED')):
            with self.subTest(changed=changed):
                result = main.build_outcome(report, 'a'*40, 'success', dict(steps, **changed))
                self.assertEqual(result['status'], expected)
                self.assertFalse(result['publication_authorized'])
                self.assertFalse(result['release_qualified'])
        self.assertEqual(main.build_outcome(report, 'e'*40, 'success', steps)['status'], 'EVIDENCE_UNVERIFIED')
        refused = dict(report, status='CLEAN_REVIEW_REQUIRED', build_eligible=False, candidate=None)
        self.assertEqual(main.build_outcome(refused, '', 'failure', {})['status'], 'REVIEW_REQUIRED')
        self.assertEqual(main.build_outcome(dict(refused, status='CREDENTIAL_REFUSED'), '', 'failure', {})['status'], 'REHEARSAL_REFUSED')
        self.assertEqual(main.build_outcome(dict(report, complete=False), 'a'*40, 'success', steps)['status'], 'EVIDENCE_UNVERIFIED')

    def test_build_outcome_cli_writes_exclusive_evidence(self):
        source = self.fixture.root/'review.json'
        source.write_text(json.dumps({'schema': main.SCHEMA, 'complete': True, 'publication_authorized': False,
                                      'status': 'CLEAN_REVIEW_REQUIRED', 'build_eligible': False, 'candidate': None}))
        result = self.fixture.root/'build-outcome.json'
        argv = [sys.executable, '-B', str(ROOT/'scripts/instadmx_main_compat.py'), '--report', str(source), '--record-build-outcome', str(result)]
        env = dict(os.environ, REHEARSAL_OUTCOME='failure', CANDIDATE_SHA='')
        observed = subprocess.run(argv, env=env, capture_output=True, text=True)
        self.assertEqual(observed.returncode, 0, observed.stderr)
        self.assertEqual(json.loads(result.read_text())['status'], 'REVIEW_REQUIRED')
        before = result.read_bytes()
        self.assertEqual(subprocess.run(argv, env=env, capture_output=True).returncode, 2)
        self.assertEqual(result.read_bytes(), before)

    def test_workflow_read_only_and_full_candidate_roster(self):
        workflow=(ROOT/'.github/workflows/instadmx-main-compat.yml').read_text()
        self.assertIn('contents: read',workflow)
        for prohibited in ('contents: write','pull-requests: write','secrets.','gh pr','git push','actions/cache','upload-artifact@v4\n        with:\n          name: instadmx-debug'):
            self.assertNotIn(prohibited,workflow)
        self.assertIn('persist-credentials: false',workflow)
        self.assertIn('GIT_CONFIG_NOSYSTEM: "1"',workflow)
        self.assertIn('GIT_CONFIG_GLOBAL: /dev/null',workflow)
        self.assertIn('workflow_dispatch:',workflow)
        for key in main.REVIEW_FIELDS:
            self.assertIn('review_'+key+':',workflow)
            self.assertIn('REVIEW_'+key.upper()+': ${{ inputs.review_'+key+' }}',workflow)
        self.assertIn('REHEARSAL_REPORT_SHA256: ${{ steps.rehearsal.outputs.report_sha256 }}',workflow)
        self.assertIn('schedule:',workflow)
        for required in ('go build ./...','go vet ./...','go test ./...','scripts/instadmx_regressions.py','testDebugUnitTest','assembleDebugAndroidTest','instadmx_compat.py build'):
            self.assertIn(required,workflow)
        self.assertIn("steps.rehearsal.outputs.build == 'true'",workflow)
