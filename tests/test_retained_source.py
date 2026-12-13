"""P03 tests against the actual retained-source import, not historical blobs."""
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from scripts import instadmx_retained_source as retained

ROOT = Path(__file__).resolve().parents[1]


class RetainedSourceTests(unittest.TestCase):
    def test_actual_projection_is_read_only_and_exact(self):
        def source_state():
            index = Path(retained.git(ROOT, 'rev-parse', '--path-format=absolute',
                                      '--git-path', 'index').decode().strip())
            return (retained.git(ROOT, 'show-ref'),
                    retained.git(ROOT, 'status', '--porcelain=v1', '-z'),
                    hashlib.sha256(index.read_bytes()).hexdigest(),
                    retained.git(ROOT, 'count-objects', '-v'))
        before = source_state()
        result = retained.project(ROOT)
        self.assertEqual(result['historical_tree'], retained.FORK)
        self.assertEqual(result['retained_count'], 122)
        self.assertEqual(result['documentation_delta'], [retained.ROADMAP])
        self.assertNotEqual(result['live_tree'], retained.FORK)
        self.assertEqual(result, retained.project(ROOT))
        self.assertEqual(before, source_state())

    def fixture(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        stack = root / retained.STACK
        stack.mkdir(parents=True)
        for name in ('inventory.json', 'series.json', 'retained-source.json'):
            shutil.copy2(ROOT / retained.STACK / name, stack / name)
        manifest = json.loads((stack / 'retained-source.json').read_bytes())
        rows = manifest['files'] + manifest['post_replay_controls']
        for row in rows:
            p = root / row['path']
            p.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / row['path'], p)
        return root, rows

    def test_all_actual_bytes_match_manifest(self):
        _, result = retained.capture(ROOT)
        self.assertEqual(len(result), 122)
        inventory, _, manifest, _, _ = retained.read_inputs(ROOT)
        controls = retained.capture_controls(ROOT, inventory, manifest)
        self.assertEqual(len(controls), 1)
        self.assertEqual({row['path'] for row, _ in result + controls
                          if row['historical_blob'] != row['blob']}, retained.MIGRATION_DELTA)

    def test_changed_missing_and_wrong_mode_refused(self):
        root, rows = self.fixture()
        row = next(r for r in rows if r['mode'] == '100644' and r['path'] != retained.ROADMAP)
        p = root / row['path']
        original = p.read_bytes()
        p.write_bytes(original + b'x')
        with self.assertRaises(retained.RetainedSourceError):
            retained.capture(root)
        p.write_bytes(original)
        p.chmod(0o755)
        with self.assertRaises(retained.RetainedSourceError):
            retained.capture(root)
        p.unlink()
        with self.assertRaises(OSError):
            retained.capture(root)

    def test_symlink_file_and_directory_refused(self):
        root, rows = self.fixture()
        row = rows[0]
        p = root / row['path']
        p.unlink()
        p.symlink_to(ROOT / row['path'])
        with self.assertRaises(OSError):
            retained.capture(root)
        p.unlink()
        shutil.copy2(ROOT / row['path'], p)
        parent = p.parent
        shutil.rmtree(parent)
        parent.symlink_to((ROOT / row['path']).parent, target_is_directory=True)
        with self.assertRaises(OSError):
            retained.capture(root)

    def test_manifest_roster_and_extraction_mutations_refused(self):
        root, _ = self.fixture()
        manifest = root / retained.STACK / 'retained-source.json'
        initial = manifest.read_bytes()
        data = json.loads(initial)
        data['files'].pop()
        manifest.write_text(json.dumps(data))
        with self.assertRaises(retained.RetainedSourceError):
            retained.capture(root)
        manifest.write_bytes(initial)
        series = root / retained.STACK / 'series.json'
        series.write_bytes(series.read_bytes() + b'\n')
        with self.assertRaises(retained.RetainedSourceError):
            retained.capture(root)

    def test_unsafe_paths_and_duplicate_json_refused(self):
        for path in ('../outside', '/absolute', 'a//b', 'a/.git/b', 'a\\b', ''):
            with self.subTest(path=path), self.assertRaises(retained.RetainedSourceError):
                retained.path_parts(path)
        with self.assertRaises(retained.RetainedSourceError):
            json.loads('{"schema":1,"schema":2}', object_pairs_hook=retained.unique)

    def test_nonregular_file_refused_without_blocking(self):
        import os
        root, rows = self.fixture()
        p = root / rows[0]['path']
        p.unlink()
        os.mkfifo(p)
        with self.assertRaises(retained.RetainedSourceError):
            retained.capture(root)


if __name__ == '__main__':
    unittest.main()
