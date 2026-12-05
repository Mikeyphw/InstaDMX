"""Exercise replay and rollback with real, disposable Git history."""
import copy
import json
import os
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

from tests.test_compatibility import ROOT, isolate_git, sync

sys.path.insert(0, str(ROOT / 'scripts'))
import instadmx_replay as replay


class HistoricalReplayTests(unittest.TestCase):
    def setUp(self):
        isolate_git(self)
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.repo = self.root / 'repo'
        self.repo.mkdir()
        self.git('init', '-q', '-b', 'main')
        self.git('config', 'user.name', 'Replay Fixture')
        self.git('config', 'user.email', 'replay@example.invalid')
        self.write('shared.txt', 'original\n')
        prior = self.commit('upstream v1.15.0')
        self.git('branch', 'incoming')
        self.write('shared.txt', 'fork\n')
        self.write('fork.txt', 'preserve exact fork bytes\n')
        self.write(sync.PROVENANCE, self.provenance(prior, 'v1.15.0'))
        base = self.commit('fork base')
        self.git('checkout', '-q', 'incoming')
        self.write('shared.txt', 'upstream\n')
        self.write('new.txt', 'new upstream file\n')
        upstream = self.commit('upstream v1.16.0')
        self.git('checkout', '-q', '--detach', base)
        self.git('merge', '--no-ff', '--no-commit', upstream, allowed=(1,))
        conflicts = sync.conflict_index(self.repo)
        self.write('shared.txt', 'reviewed fork and upstream\n')
        self.write(sync.PROVENANCE, self.provenance(upstream, 'v1.16.0'))
        candidate = self.commit('reviewed resolution')
        self.git('checkout', '-q', 'main')
        self.git('merge', '--no-ff', '-qm', 'accepted review', candidate)
        accepted = self.git('rev-parse', 'HEAD')
        self.write(sync.OWNERSHIP, (ROOT / sync.OWNERSHIP).read_text())
        checkpoint = self.commit('ownership-aware checkpoint')
        self.plan = {'schema': 'instadmx.historical-replay-plan.v1',
                     'release': {'base': self.identity(base), 'upstream': self.identity(upstream),
                                 'reviewed': self.identity(candidate), 'accepted': self.identity(accepted),
                                 'tag': 'v1.16.0', 'conflicts': conflicts, 'preserve': ['fork.txt']},
                     'checkpoints': [self.identity(checkpoint)]}
        self.write(replay.PLAN, json.dumps(self.plan))
        self.head = self.commit('commit replay plan')

    def git(self, *args, allowed=(0,)):
        p = subprocess.run(['git', '-C', str(self.repo), *args], text=True, capture_output=True, check=False)
        self.assertIn(p.returncode, allowed, (args, p.stderr))
        return p.stdout.strip()

    def write(self, name, text):
        p = self.repo / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text, encoding='utf-8')

    def commit(self, message):
        self.git('add', '-A')
        self.git('commit', '-qm', message)
        return self.git('rev-parse', 'HEAD')

    def identity(self, commit):
        return {'commit': commit, 'tree': self.git('rev-parse', commit + '^{tree}')}

    def provenance(self, commit, tag):
        return json.dumps({'repository': sync.UPSTREAM, 'tag': tag, **self.identity(commit)}, indent=2) + '\n'

    def invoke(self, report):
        return subprocess.run([sys.executable, '-B', str(ROOT / 'scripts/instadmx_replay.py'),
                               '--repo', str(self.repo), '--report', str(report)], capture_output=True, text=True, check=False)

    def test_actual_conflict_rollback_reviewed_replay_and_repetition(self):
        before = self.git('show-ref')
        self.write('dirty.txt', 'owner file must survive')
        first = self.root / 'first.json'
        second = self.root / 'second.json'
        for report in (first, second):
            proc = self.invoke(report)
            self.assertEqual(proc.returncode, 0, proc.stderr)
        row = json.loads(first.read_bytes())
        self.assertEqual(first.read_bytes(), second.read_bytes())
        self.assertEqual(row['status'], 'REPLAY_VERIFIED')
        self.assertEqual(row['release']['conflicts'], self.plan['release']['conflicts'])
        self.assertEqual(row['release']['rollback_tree'], self.plan['release']['base']['tree'])
        self.assertEqual(row['release']['replayed_tree'], self.plan['release']['reviewed']['tree'])
        self.assertEqual(row['release']['repetitions'], 2)
        self.assertEqual(row['checkpoints'][0]['status'], 'ALREADY_INTEGRATED')
        self.assertEqual(row['remote_actions'], [])
        self.assertFalse(row['publication_authorized'])
        self.assertEqual(self.git('show-ref'), before)
        self.assertEqual(self.git('rev-parse', 'HEAD'), self.head)
        self.assertEqual((self.repo / 'dirty.txt').read_text(), 'owner file must survive')

    def test_tampered_tree_refusal_is_durable_and_no_overwrite(self):
        self.plan['release']['reviewed']['tree'] = 'f' * 40
        self.write(replay.PLAN, json.dumps(self.plan))
        self.commit('tamper tree')
        path = self.root / 'failure.json'
        p = self.invoke(path)
        self.assertEqual(p.returncode, 2, p.stderr)
        row = json.loads(path.read_bytes())
        self.assertTrue(row['complete'])
        self.assertFalse(row['publication_authorized'])
        self.assertNotEqual(row['status'], 'REPLAY_VERIFIED')
        before = path.read_bytes()
        self.assertEqual(self.invoke(path).returncode, 2)
        self.assertEqual(path.read_bytes(), before)

    def test_conflict_pin_drift_refused_after_verified_abort(self):
        self.plan['release']['conflicts'][0]['stages']['2']['blob'] = 'f' * 40
        self.write(replay.PLAN, json.dumps(self.plan))
        self.commit('tamper conflict')
        path = self.root / 'failure.json'
        self.assertEqual(self.invoke(path).returncode, 2)
        row = json.loads(path.read_bytes())
        self.assertEqual(row['release']['rollback_tree'], self.plan['release']['base']['tree'])
        self.assertNotEqual(row['status'], 'REPLAY_VERIFIED')
        self.assertEqual(self.git('status', '--porcelain'), '')

    def test_preserved_fork_file_change_refused(self):
        self.plan['release']['preserve'] = ['shared.txt']
        self.write(replay.PLAN, json.dumps(self.plan))
        self.commit('incorrect preservation promise')
        self.assertEqual(self.invoke(self.root / 'failure.json').returncode, 2)

    def test_dirty_plan_not_used_and_report_inside_repo_refused(self):
        self.write(replay.PLAN, '{bad uncommitted plan')
        self.assertEqual(self.invoke(self.root / 'committed.json').returncode, 0)
        inside = self.repo / 'forbidden.json'
        self.assertEqual(self.invoke(inside).returncode, 2)
        self.assertFalse(inside.exists())

    def test_git_execution_override_refused_without_effect(self):
        self.git('config', 'merge.fixture.driver', 'touch ' + str(self.root / 'marker'))
        path = self.root / 'refused.json'
        self.assertEqual(self.invoke(path).returncode, 2)
        self.assertFalse((self.root / 'marker').exists())
        self.assertEqual(self.git('rev-parse', 'HEAD'), self.head)

    def test_interrupted_export_retains_failure_and_allows_fresh_report(self):
        binary = shutil.which('git')
        self.assertIsNotNone(binary)
        shim = self.root / 'bin'
        shim.mkdir()
        marker = self.root / 'export-started'
        wrapper = shim / 'git'
        shell = shutil.which('sh')
        self.assertIsNotNone(shell)
        wrapper.write_text(f"#!{shell}\n"
                           "for arg in \"$@\"; do\n"
                           "  if [ \"$arg\" = pack-objects ]; then\n"
                           f"    : > {shlex.quote(str(marker))}\n"
                           f"    exec {shlex.quote(sys.executable)} -c 'import time; time.sleep(30)'\n"
                           "  fi\ndone\n"
                           f"exec {shlex.quote(binary)} \"$@\"\n")
        wrapper.chmod(0o700)
        scratch = self.root / 'scratch'
        scratch.mkdir()
        env = dict(os.environ, PATH=str(shim) + os.pathsep + os.environ['PATH'], TMPDIR=str(scratch))
        before = self.git('show-ref')
        report = self.root / 'interrupted.json'
        argv = [sys.executable, '-B', str(ROOT / 'scripts/instadmx_replay.py'), '--repo', str(self.repo), '--report', str(report)]
        with subprocess.Popen(argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=env) as child:
            try:
                deadline = time.monotonic() + 15
                while not marker.exists() and child.poll() is None and time.monotonic() < deadline:
                    time.sleep(.02)
                self.assertTrue(marker.exists(), 'controlled export did not start')
                child.send_signal(signal.SIGTERM)
                child.communicate(timeout=10)
                self.assertEqual(child.returncode, 143)
            finally:
                if child.poll() is None:
                    child.kill()
                    child.communicate()
        observed = json.loads(report.read_bytes())
        self.assertTrue(observed['complete'])
        self.assertTrue(observed['source_preserved'])
        self.assertEqual(observed['status'], 'INFRASTRUCTURE_FAILURE')
        self.assertEqual(observed['remote_actions'], [])
        self.assertEqual(list(scratch.iterdir()), [])
        self.assertEqual(self.git('show-ref'), before)
        self.assertEqual(self.invoke(self.root / 'retry.json').returncode, 0)
        original = report.read_bytes()
        self.assertEqual(self.invoke(report).returncode, 2)
        self.assertEqual(report.read_bytes(), original)

    def test_replacement_history_refused(self):
        base = self.plan['release']['base']['commit']
        self.git('replace', base, self.plan['release']['reviewed']['commit'])
        path = self.root / 'replace-refused.json'
        self.assertEqual(self.invoke(path).returncode, 2)
        row = json.loads(path.read_bytes())
        self.assertTrue(row['complete'])
        self.assertFalse(row['publication_authorized'])

    def test_hosted_replay_evidence_route(self):
        workflow = (ROOT / '.github/workflows/instadmx-ci.yml').read_text()
        self.assertIn('fetch-depth: 0', workflow)
        self.assertIn('id: historical_replay', workflow)
        self.assertIn('python3 -B scripts/instadmx_replay.py --report', workflow)
        self.assertIn("if: always() && steps.historical_replay.outcome != 'skipped'", workflow)
        self.assertIn('name: instadmx-historical-replay', workflow)
        self.assertLess(workflow.index('scripts/instadmx_replay.py --report'), workflow.index('Set up JDK 25'))

    def test_missing_and_unreachable_checkpoint_refused(self):
        for commit in ('f' * 40, self.plan['release']['base']['commit']):
            with self.subTest(commit=commit):
                plan = copy.deepcopy(self.plan)
                plan['checkpoints'] = [{'commit': commit, 'tree': self.plan['release']['base']['tree']}]
                self.write(replay.PLAN, json.dumps(plan))
                self.commit('bad checkpoint ' + commit)
                self.assertEqual(self.invoke(self.root / (commit + '.json')).returncode, 2)


if __name__ == '__main__':
    unittest.main()
