"""Rehearse historical synchronization and rollback without publishing or executing candidate code."""
import argparse
import hashlib
import json
import os
import signal
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from pathlib import Path

import instadmx_main_compat as compat
import instadmx_sync as sync

PLAN = 'config/instadmx-assets/instadmx-replay.json'
SCHEMA = 'instadmx.historical-replay.v1'


class ReplayInterrupted(BaseException):
    def __init__(self, signum):
        self.signum = signum


def terminate(signum, _frame):
    raise ReplayInterrupted(signum)


def require(condition, reason):
    if not condition:
        raise sync.SyncError(reason, status='REPLAY_REFUSED')


def identity(cwd, commit):
    require(isinstance(commit, str) and sync.SHA.fullmatch(commit), 'Invalid commit identity')
    require(sync.git(cwd, 'cat-file', '-t', commit) == 'commit', 'Expected commit object')
    return {'commit': commit, 'tree': sync.git(cwd, 'rev-parse', commit + '^{tree}')}


def verify_identity(cwd, pin):
    require(isinstance(pin, dict) and set(pin) == {'commit', 'tree'}
            and isinstance(pin['tree'], str) and sync.SHA.fullmatch(pin['tree']), 'Invalid source pin')
    require(identity(cwd, pin['commit']) == pin, 'Pinned source tree differs')
    return pin['commit']


def read_plan(cwd, head):
    require(sync.git(cwd, 'ls-tree', head, '--', PLAN).startswith('100644 blob '), 'Missing committed replay plan')
    raw = sync.run(cwd, 'git', 'show', f'{head}:{PLAN}', binary=True).stdout
    require(len(raw) <= 131072, 'Oversized replay plan')
    plan = json.loads(raw.decode('utf-8'), object_pairs_hook=sync.unique_object)
    require(isinstance(plan, dict) and set(plan) == {'schema', 'release', 'checkpoints'}
            and plan['schema'] == 'instadmx.historical-replay-plan.v1', 'Unknown replay plan schema')
    release = plan['release']
    require(isinstance(release, dict) and set(release) == {'base', 'upstream', 'reviewed', 'accepted', 'tag', 'conflicts', 'preserve'},
            'Invalid release replay record')
    require(isinstance(release['tag'], str) and sync.TAG.fullmatch(release['tag']), 'Invalid release tag')
    conflicts = release['conflicts']
    require(isinstance(conflicts, list) and 0 < len(conflicts) <= 256, 'Invalid historical conflict roster')
    for row in conflicts:
        require(isinstance(row, dict) and set(row) == {'path', 'kind', 'stages'} and sync.safe_policy_path(row['path'])
                and isinstance(row['kind'], str) and isinstance(row['stages'], dict)
                and 2 <= len(row['stages']) <= 3 and set(row['stages']) <= {'1', '2', '3'}, 'Invalid historical conflict record')
        for stage in row['stages'].values():
            require(isinstance(stage, dict) and set(stage) == {'mode', 'blob'} and stage['mode'] in ('100644', '100755')
                    and isinstance(stage['blob'], str) and sync.SHA.fullmatch(stage['blob']), 'Invalid conflict stage pin')
    require([r['path'] for r in conflicts] == sorted({r['path'] for r in conflicts}), 'Unsorted or duplicate conflict paths')
    preserve = release['preserve']
    require(isinstance(preserve, list) and 0 < len(preserve) <= 256 and all(sync.safe_policy_path(p) for p in preserve)
            and preserve == sorted(set(preserve)), 'Invalid preservation roster')
    points = plan['checkpoints']
    require(isinstance(points, list) and 0 < len(points) <= 16, 'Invalid checkpoint roster')
    base, upstream, reviewed, accepted = [verify_identity(cwd, release[key]) for key in ('base', 'upstream', 'reviewed', 'accepted')]
    require(sync.git(cwd, 'show', '-s', '--format=%P', reviewed).split() == [base, upstream], 'Historical merge parents differ')
    require(sync.git(cwd, 'show', '-s', '--format=%P', accepted).split() == [base, reviewed]
            and release['accepted']['tree'] == release['reviewed']['tree'], 'Accepted merge differs from reviewed tree')
    previous = accepted
    for point in points:
        commit = verify_identity(cwd, point)
        require(commit != previous and sync.ancestor(cwd, previous, commit), 'Checkpoint history is not ordered')
        previous = commit
    require(sync.ancestor(cwd, previous, head), 'Historical checkpoint is not in source ancestry')
    return plan, hashlib.sha256(raw).hexdigest()


def source_state(cwd):
    # Optional Git locks are disabled in the replay environment, so inspection
    # cannot refresh the owner's index or rewrite FETCH_HEAD.
    result = {'head': sync.git(cwd, 'rev-parse', 'HEAD'),
              'symbolic_head': sync.run(cwd, 'git', 'symbolic-ref', '-q', 'HEAD', allowed=(0, 1)).stdout,
              'refs': sync.git(cwd, 'for-each-ref', '--format=%(refname) %(objectname)')}
    for name in ('index', 'FETCH_HEAD'):
        path = Path(sync.git(cwd, 'rev-parse', '--path-format=absolute', '--git-path', name))
        require(not path.is_symlink() and (not path.exists() or path.is_file()), 'Unsafe source Git state path')
        result[name] = hashlib.sha256(path.read_bytes()).hexdigest() if path.exists() else None
    return result


@contextmanager
def replay_environment(*, private=False):
    overrides = {'GIT_NO_REPLACE_OBJECTS': '1', 'GIT_NO_LAZY_FETCH': '1', 'GIT_ALLOW_PROTOCOL': '',
                 'GIT_OPTIONAL_LOCKS': '0', 'GIT_TERMINAL_PROMPT': '0'}
    if private:
        overrides.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull)
    remove = {'GH_TOKEN', 'GITHUB_TOKEN', 'INSTADMX_MIRROR_TOKEN', 'GH_ENTERPRISE_TOKEN'}
    old = {key: os.environ.get(key) for key in set(overrides) | remove}
    try:
        os.environ.update(overrides)
        for key in remove:
            os.environ.pop(key, None)
        yield
    finally:
        for key, value in old.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value


def make_private_repo(cwd, root, source):
    repo = root / 'repo'
    repo.mkdir()
    sync.git(repo, 'init', '-q', '--template=', '-b', 'replay')
    for key, value in (('user.name', 'InstaDMX Replay'), ('user.email', 'replay@users.noreply.github.com'),
                       ('core.autocrlf', 'false'), ('core.filemode', 'true'), ('core.quotePath', 'true'),
                       ('diff.algorithm', 'myers'), ('commit.gpgsign', 'false')):
        sync.git(repo, 'config', key, value)
    pack = root / 'source.pack'
    with pack.open('xb') as output:
        result = subprocess.run(['git', '-c', 'core.hooksPath=/dev/null', '-c', 'pack.threads=1',
                                 'pack-objects', '--stdout', '--revs', '--quiet'], cwd=cwd, check=False,
                                input=(source + '\n').encode('ascii'), stdout=output,
                                stderr=subprocess.PIPE, timeout=180)
    require(result.returncode == 0, 'Historical object export failed')
    with pack.open('rb') as stream:
        result = subprocess.run(['git', '-c', 'core.hooksPath=/dev/null', 'index-pack', '--stdin'], cwd=repo, check=False,
                                stdin=stream, capture_output=True, timeout=180)
    require(result.returncode == 0, 'Historical object import failed')
    pack.unlink()
    sync.git(repo, 'fsck', '--connectivity-only', '--no-dangling', source)
    require(not sync.git(repo, 'remote'), 'Replay repository must have no remotes')
    return repo


def clean_base(cwd, pin):
    require(sync.git(cwd, 'rev-parse', 'HEAD') == pin['commit']
            and sync.git(cwd, 'write-tree') == pin['tree']
            and not sync.git(cwd, 'status', '--porcelain', '--untracked-files=all', '--ignored')
            and sync.run(cwd, 'git', 'rev-parse', '--verify', 'MERGE_HEAD', allowed=(0, 128)).returncode == 128,
            'Rollback did not restore exact clean base')


def replay_release(cwd, root, plan, report):
    base, upstream, reviewed = (plan[key]['commit'] for key in ('base', 'upstream', 'reviewed'))
    tag = plan['tag']
    before = sync.verify_upstream_continuity(cwd, base, upstream, upstream, tag)
    after = sync.recorded_provenance(cwd, reviewed)
    require(after == {'repository': sync.UPSTREAM, 'tag': tag, **plan['upstream']}, 'Reviewed provenance differs')
    require(sync.recorded_provenance(cwd, plan['accepted']['commit']) == after, 'Accepted provenance differs')
    preserved = {}
    for path in plan['preserve']:
        original = sync.git(cwd, 'ls-tree', base, '--', path)
        require(original.startswith(('100644 blob ', '100755 blob ')) and original == sync.git(cwd, 'ls-tree', reviewed, '--', path),
                'Preserved fork path differs')
        preserved[path] = original.split('\t', 1)[0].split()[-1]
    report.update(base=plan['base'], reviewed=plan['reviewed'], accepted=plan['accepted'], upstream=plan['upstream'],
                  previous_provenance=before, reviewed_provenance=after, preserved_blobs=preserved)
    sync.git(cwd, 'checkout', '-q', '--detach', base)
    clean_base(cwd, plan['base'])
    # The historical M10 base predates the ownership policy. Exercise the
    # current conflict/abort implementation, but do not retroactively grant
    # automatic approval under a policy that did not yet exist.
    observed = {'unsafe_checkout': False, 'paths': [], 'conflicts': []}
    try:
        sync.prepare_merge(cwd, base, upstream, tag, report=observed)
    except sync.SyncError:
        clean_base(cwd, plan['base'])
        report['rollback_tree'] = plan['base']['tree']
        conflicts = [{k: v for k, v in row.items() if k != 'owner'} for row in observed['conflicts']]
        report['conflicts'] = conflicts
        require(conflicts == plan['conflicts'], 'Historical conflict evidence differs')
    else:
        raise sync.SyncError('Historical conflict was not reproduced', status='REPLAY_REFUSED')
    # Replay the *previously accepted* binary patch, not an invented conflict
    # resolution. Check the index and worktree before and after both inverses.
    patch = root / 'reviewed.patch'
    data = sync.run(cwd, 'git', 'diff', '--binary', '--full-index', '--no-renames', '--no-ext-diff',
                    '--no-textconv', '--no-color', '--src-prefix=a/', '--dst-prefix=b/', base, reviewed, '--', binary=True).stdout
    require(bool(data), 'Empty historical resolution patch')
    patch.write_bytes(data)
    report['patch_sha256'] = hashlib.sha256(data).hexdigest()
    report['repetitions'] = 0
    for _ in range(2):
        sync.git(cwd, 'apply', '--check', '--index', '--binary', str(patch))
        sync.git(cwd, 'apply', '--index', '--binary', str(patch))
        require(sync.git(cwd, 'write-tree') == plan['reviewed']['tree']
                and not sync.git(cwd, 'diff', '--name-only')
                and sync.git(cwd, 'rev-parse', 'HEAD') == base, 'Replayed tree differs')
        report['replayed_tree'] = plan['reviewed']['tree']
        sync.git(cwd, 'apply', '--check', '--reverse', '--index', '--binary', str(patch))
        sync.git(cwd, 'apply', '--reverse', '--index', '--binary', str(patch))
        clean_base(cwd, plan['base'])
        report['repetitions'] += 1
    require(sync.recorded_provenance(cwd, base) == before, 'Rollback provenance differs')


def replay_checkpoint(cwd, pin, release):
    commit = pin['commit']
    upstream = release['upstream']['commit']
    tag = release['tag']
    sync.git(cwd, 'checkout', '-q', '--detach', commit)
    clean_base(cwd, pin)
    expected = {'repository': sync.UPSTREAM, 'tag': tag, **release['upstream']}
    require(sync.recorded_provenance(cwd, commit) == expected, 'Checkpoint provenance differs')
    stable = sync.plan_ownership(cwd, commit, upstream, tag)
    require(stable['previous_upstream'] == upstream and not any(row['upstream'] for row in stable['paths']), 'Integrated stable release has incoming changes')
    require(sync.prepare_merge(cwd, commit, upstream, tag, report=stable) is None, 'Repeated stable synchronization was not a no-op')
    for _ in range(2):
        result = compat.rehearse(cwd, commit, upstream)
        require(result['status'] == 'ALREADY_INTEGRATED' and result['tree'] == pin['tree']
                and result['stable_provenance'] == expected and not result['build_eligible']
                and not result['publication_authorized'], 'Integrated compatibility rehearsal differs')
        clean_base(cwd, pin)
    return dict(pin, status='ALREADY_INTEGRATED', stable_provenance=expected, repetitions=2,
                policy_sha256=stable['policy_sha256'])


def execute(cwd, receipt):
    report = receipt.report
    with replay_environment():
        sync.git_execution_preflight(cwd)
        sync.graph_check(cwd)
        state = source_state(cwd)
        try:
            report['source'] = identity(cwd, state['head'])
            plan, digest = read_plan(cwd, state['head'])
            report['plan_sha256'] = digest
            receipt.stage('isolated_replay')
            with tempfile.TemporaryDirectory(prefix='instadmx-history-') as directory, replay_environment(private=True):
                root = Path(directory)
                private = make_private_repo(cwd, root, state['head'])
                report['release'] = {}
                replay_release(private, root, plan['release'], report['release'])
                receipt.stage('integrated_checkpoints')
                report['checkpoints'] = []
                for pin in plan['checkpoints']:
                    report['checkpoints'].append(replay_checkpoint(private, pin, plan['release']))
                    receipt.checkpoint()
        finally:
            report['source_preserved'] = source_state(cwd) == state
            require(report['source_preserved'], 'Source changed during replay; no live rollback attempted')
    report.update(status='REPLAY_VERIFIED', review_required=False)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument('--report', required=True, type=Path)
    args = parser.parse_args()
    try:
        cwd = args.repo.resolve(strict=True)
        with replay_environment():
            sync.git_execution_preflight(cwd)
            require(Path(sync.git(cwd, 'rev-parse', '--show-toplevel')) == cwd, 'Expected repository root')
            report_path = args.report.absolute()
            protected = [cwd, Path(sync.git(cwd, 'rev-parse', '--absolute-git-dir')).resolve(),
                         Path(sync.git(cwd, 'rev-parse', '--path-format=absolute', '--git-common-dir')).resolve()]
            require(not any(report_path.resolve().is_relative_to(p) for p in protected), 'Report must be outside source and Git directories')
        report = {'schema': SCHEMA, 'stage': 'rehearsal', 'status': 'IN_PROGRESS', 'complete': False,
                  'publication_authorized': False, 'device_qualified': False, 'release_qualified': False, 'remote_actions': []}
        with sync.ReviewReceipt(report_path, report) as receipt:
            execute(cwd, receipt)
        return 0
    except (ReplayInterrupted, KeyboardInterrupt) as exc:
        signum = exc.signum if isinstance(exc, ReplayInterrupted) else signal.SIGINT
        print('Historical replay interrupted', file=sys.stderr)
        return 128 + signum
    except sync.FAILURES as exc:
        print('Historical replay refused: ' + type(exc).__name__, file=sys.stderr)
        return 2


if __name__ == '__main__':
    signal.signal(signal.SIGTERM, terminate)
    raise SystemExit(main())
