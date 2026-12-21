import struct
import unittest

from owned_receipts import audit_pair_archive, crc32c


def image(remaining=60, step=5442):
    data = bytearray()
    def write(fmt, *values):
        data.extend(struct.pack('>' + fmt, *values))
    def string(value):
        write('H', len(value))
        data.extend(value)
    write('4sqq', b'VCP1', 1, 9)
    string(b'voidcraft')
    string(b'space')
    write('4q4i', 1, 3, 2, 3, 1, 1, 1, 1)
    for x, left in [(1, 0), (2, remaining)]:
        write('iii', x, 0, 3)
        string(b'Block{voidcraft:hull_plating}')
        write('qdB13d', 100, .4, 0, 0, 0, 0, 1, 1, 1, left, 1, .8, 1, 0, .1, 0)
    write('qBiii', step, 0, 1, 0, 3)
    write('I', crc32c(data))
    return data


class ArchiveLedger(unittest.TestCase):
    rows = [
        'VCERODE STOCK 0 1 0 3', 'VCERODE STOCK 1 2 0 3',
        'VCPAIR LOCAL 32651 5442', 'VCERODE CLAIM true 32651 pair',
        'VCERODE PRECHECK 5442 true 140 0', 'VCERODE SENT 5442 true 0 0',
        'VCPAIR RESULT 32651 140 140 8 9 0 1 0 5 83 0 0 3',
        'VCPAIR STOP 0 1 1 true', 'VCERODE LOSS 5442 0 0 1 0 3',
        'VCERODE EDIT 850 0 1 0 100 90 400']

    def test_preserves_partial_work_separately_from_export_and_failures(self):
        self.assertEqual(crc32c(b'123456789'), 0xe3069283)
        self.assertEqual(audit_pair_archive(image(), self.rows, {(2, 0, 3)}),
                         (140, 100, 40, 1, 8))

    def test_release_requires_last_ack_and_clear_native_geometry_before_archive(self):
        release = self.rows[:7] + [
            "VCERODE OWNED 32651", "VCPAIR LOCAL 32657 5443",
            "VCPAIR RESULT 32657 0 0 0 1 1 1 1 0 40 0 0 0", "VCERODE OWNED 32657",
            "VCERODE RETURN true 32663 pair", "VCPAIR STOP 1 1 1 true"] + self.rows[-2:]
        saved = {(2, 0, 3)}
        self.assertEqual(audit_pair_archive(image(), release, saved, release=True),
                         (140, 100, 40, 1, 8))
        with self.assertRaises(ValueError):
            audit_pair_archive(image(), self.rows, saved, release=True)
        with self.assertRaises(ValueError):
            audit_pair_archive(image(), release, saved)
        with self.assertRaises(ValueError):
            audit_pair_archive(image(62), release, saved, release=True)

    def test_rejects_wrong_step_surviving_work_and_corruption(self):
        bad = image()
        bad[-1] ^= 1
        for sample in (bad, image(61), image(step=32651), image()[:-1], image()+b'!'):
            with self.assertRaises(ValueError):
                audit_pair_archive(sample, self.rows, {(2, 0, 3)})
