"""Execute the actual limited-media DAO/cleanup SQL against the committed Room schema."""
import json
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / 'app/src/main/java/com/goldrift/instadm/data/db'
SCHEMA = ROOT / 'app/schemas/com.goldrift.instadm.data.db.InstaDmDatabase/18.json'


def kotlin_strings(code):
    return ''.join(json.loads(token) for token in re.findall(r'"(?:\\.|[^"\\])*"', code))


def dao_sql(name):
    source = (DATA / 'MessageDao.kt').read_text()
    declaration = re.search(r'@Query\(([^@]*?)\)\s*(?:suspend )?fun ' + name + r'\(', source, re.S)
    if declaration is None:
        raise AssertionError(f'Missing DAO statement: {name}')
    return kotlin_strings(declaration.group(1))


def cleanup_sql():
    source = (DATA / 'InstaDmDatabase.kt').read_text()
    return kotlin_strings(source.split('const val REDACT_RESTRICTED_ATTACHMENTS_SQL =', 1)[1].split('\n\n', 1)[0])


class LimitedMediaSqlTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.row_factory = sqlite3.Row
        self.db.execute('PRAGMA foreign_keys = ON')
        self.entities = {e['tableName']: e for e in json.loads(SCHEMA.read_text())['database']['entities']}
        for table in ('threads', 'messages', 'attachments'):
            self.db.execute(self.entities[table]['createSql'].replace('${TABLE_NAME}', table))
        for thread, message in [('t1', 'm1'), ('t2', 'm2')]:
            self.add('threads', id=thread)
            self.add('messages', id=message, thread_id=thread, status='sent')
        for index, (flag, mode) in enumerate([(0, ''), (1, 'viewed'), (1, 'replayed'), (0, 'future'), (1, ''), (0, 'replayed'), (2, 'unknown')]):
            self.add('attachments', message_id='m1', part_index=index, kind='video', view_once=flag, view_mode=mode,
                     remote_fbid='remote', url='https://example.invalid/video', preview_url='https://example.invalid/preview',
                     local_path='/cache/previous', width=640, height=480, duration_ms=123, mime_type='video/mp4',
                     waveform='[0.5]', transcript='sensitive transcript', download_state='ready', target_id='target', shortcode='code', target_url='https://example.invalid', title='title', subtitle='subtitle')
        self.add('attachments', message_id='m2', part_index=0, kind='video', view_once=1, view_mode='replayed')

    def tearDown(self):
        self.db.close()

    def add(self, table, **values):
        fields = self.entities[table]['fields']
        row = {f['columnName']: 0 if f['affinity'] == 'INTEGER' else '' if f.get('notNull') else None for f in fields}
        row.update(values)
        cols = ','.join(row)
        self.db.execute(f'INSERT INTO {table} ({cols}) VALUES ({",".join("?" for _ in row)})', tuple(row.values()))

    def row(self, index):
        return dict(self.db.execute('SELECT * FROM attachments WHERE message_id = ? AND part_index = ?', ('m1', index)).fetchone())

    def test_existing_restricted_rows_redact_payload_and_keep_identity(self):
        ordinary = self.row(0)
        self.db.execute(cleanup_sql())
        self.db.execute(kotlin_strings((DATA / "InstaDmDatabase.kt").read_text().split("const val REDACT_RESTRICTED_TRANSCRIPTS_SQL =", 1)[1].split("\n\n", 1)[0]))
        self.assertEqual(self.row(0), ordinary)
        for index, expected_mode in enumerate(('viewed', 'replayed', 'unknown', 'unknown', 'replayed', 'unknown'), 1):
            row = self.row(index)
            self.assertEqual((row['message_id'], row['part_index'], row['kind'], row['view_once'], row['view_mode']), ('m1', index, 'video', 1, expected_mode))
            for key in ('remote_fbid', 'url', 'preview_url', 'local_path', 'mime_type', 'target_id', 'shortcode', 'title', 'subtitle', 'target_url'):
                self.assertEqual(row[key], '', (index, key))
            for key in ('width', 'height', 'duration_ms'):
                self.assertEqual(row[key], 0, (index, key))
            self.assertIsNone(row['waveform'])
            self.assertIsNone(row['transcript'])
            self.assertEqual(row['download_state'], 'none')
        # Redaction is idempotent (no writes to already-clean rows).
        self.assertEqual(self.db.execute(cleanup_sql()).rowcount, 0)

    def test_late_download_waveform_and_file_writes_refuse_restricted_rows(self):
        for name in ('markAttachmentReady', 'setAttachmentWaveform', 'setAttachmentFile'):
            sql = dao_sql(name)
            for index in range(7):
                old = self.row(index)
                result = self.db.execute(sql, {'messageId': 'm1', 'partIndex': index, 'path': '/cache/new', 'uri': 'file:/cache/new', 'waveform': '[0.9]'})
                self.assertEqual(result.rowcount, int(index == 0), (name, index))
                if index:
                    self.assertEqual(self.row(index), old)

    def test_transcript_write_is_scoped_to_current_ordinary_voice_attachment(self):
        self.db.execute("UPDATE attachments SET kind='audio' WHERE message_id='m1'")
        query = dao_sql('setAttachmentTranscript')
        params = dict(threadId='t1', messageId='m1', partIndex=0, attachmentFbid='remote', transcript='new')
        for index in range(1, 7):
            self.assertEqual(self.db.execute(query, dict(params, partIndex=index)).rowcount, 0)
        for update in [dict(threadId='t2'), dict(attachmentFbid='changed'), dict(attachmentFbid='')]:
            self.assertEqual(self.db.execute(query, dict(params, **update)).rowcount, 0)
        self.assertEqual(self.db.execute(query, params).rowcount, 1)
        self.assertEqual(self.row(0)['transcript'], 'new')
        self.db.execute("UPDATE messages SET status='deleted' WHERE id='m1'")
        self.assertEqual(self.db.execute(query, params).rowcount, 0)

    def test_current_policy_and_viewer_query_are_thread_and_part_scoped(self):
        query = dao_sql('downloadableAttachment')
        for index in range(7):
            result = self.db.execute(query, {'threadId': 't1', 'messageId': 'm1', 'partIndex': index}).fetchone()
            self.assertEqual(result is not None, index == 0)
        self.assertIsNone(self.db.execute(query, {'threadId': 't1', 'messageId': 'absent', 'partIndex': 0}).fetchone())
        self.assertIsNone(self.db.execute(query, {'threadId': 't2', 'messageId': 'm1', 'partIndex': 0}).fetchone())
        self.db.execute("UPDATE messages SET status = 'deleted' WHERE id = 'm1'")
        self.assertIsNone(self.db.execute(query, {'threadId': 't1', 'messageId': 'm1', 'partIndex': 0}).fetchone())
        query = dao_sql('observeRestrictedParts')
        actual = {(r['message_id'], r['part_index']) for r in self.db.execute(query, {'threadId': 't1'})}
        self.assertEqual(actual, {('m1', index) for index in range(1, 7)})
        self.assertEqual([tuple(r) for r in self.db.execute(query, {'threadId': 't2'})], [('m2', 0)])


if __name__ == '__main__':
    unittest.main()
