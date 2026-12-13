"""Run active tests plus the unmodified historical M17 replay test roster."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from instadmx_reconstruct import git, text, require

BASE = 'd6f0e9562b43f0927c7ae46110ffa7d4ef3842b3'
TREE = 'f3ac680dec7525c0f75481df8401ff9b0bb3ea10'
HISTORICAL = frozenset(('test_patch_stack_extraction', 'test_retained_source',
    'test_patch_reconstruction', 'test_patch_policy', 'test_source_drift',
    'test_history_equivalence', 'test_reconstruction_recovery'))


def main():
    root = Path(__file__).resolve().parents[1]
    sys.path.insert(0, str(root))
    modules = {p.stem for p in (root / 'tests').glob('test_*.py')}
    require(HISTORICAL <= modules, 'historical test roster incomplete')
    with tempfile.TemporaryDirectory(prefix='instadmx-history-tests-') as tmp:
        fixture = Path(tmp) / 'source'
        git(tmp, 'init', '--template=', str(fixture))
        objects = text(root, 'rev-parse', '--path-format=absolute', '--git-path', 'objects')
        require('\n' not in objects and Path(objects).is_dir(), 'invalid object store')
        (fixture / '.git/objects/info/alternates').write_text(objects + '\n')
        git(fixture, 'update-ref', 'refs/heads/historical-fixture', BASE)
        git(fixture, '-c', 'core.hooksPath=/dev/null', 'checkout', '--detach', BASE)
        require(text(fixture, 'rev-parse', 'HEAD^{tree}') == TREE, 'historical tree mismatch')
        for module in HISTORICAL:
            path = f'tests/{module}.py'
            require((fixture / path).read_bytes() == (root / path).read_bytes(), f'historical test changed: {path}')
        result = subprocess.run([sys.executable, '-B', '-m', 'unittest', '-v',
            *('tests.' + m for m in sorted(HISTORICAL))], cwd=fixture, check=False)
    suite = unittest.defaultTestLoader.loadTestsFromNames(['tests.' + m for m in sorted(modules - HISTORICAL)])
    current = unittest.TextTestRunner(verbosity=2).run(suite)
    return 0 if result.returncode == 0 and current.wasSuccessful() else 1


if __name__ == '__main__':
    raise SystemExit(main())
