import unittest
from ridge_balance import measure

# Gravity and external loads belong to the host. Test the collision-only
# transition with a stale 10 kg native body and 8 kg remaining at impact.
TRACE = """LAND INPUT 24 0 0 0 0 0 4 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 10 10 0 0 0 0 0 0 1
LAND STEP 24 4 2 0 48 0 0 0 0 0 0 3 0 0 1 100
LAND LOAD 24 0 0 16 0 0 0 0 0 6 0 0 10 2 30 9 9
LAND RESPONSE 24 1 6
LAND MAPPED 24 10 8 6 4 0 0 -1200 0 0 0 0 0 0
LAND SURVIVOR 24 0 0 4 0 0 0 8 0 0 0 0 0 0 0 0 2 0 0 0 6 0 0 0 1"""


class GroundBalance(unittest.TestCase):
    def test_distinct_work_and_export(self):
        r = measure(TRACE.splitlines())
        self.assertEqual((r.steps, r.work, r.exported, r.last_mass), (1, 48, 4, 6))

    def test_reject_corruption(self):
        for old, new in [('30 9 9', '30 8 9'), ('-1200', '-960'), ('-1200', 'nan'),
                         ('8 6 4', '8 6 8'), ('0 10 2 30', '0 11 2 30'),
                         ('LAND RESPONSE', 'HIDDEN'), ('LAND SURVIVOR', 'HIDDEN'),
                         ('LAND RESPONSE', 'LAND RESPONSE 24 1 6\nLAND RESPONSE')]:
            with self.subTest(old=old, new=new), self.assertRaises(ValueError):
                measure(TRACE.replace(old,new).splitlines())

    def test_wrong_recipient_and_fictitious_work(self):
        sample = TRACE.replace('RESPONSE 24 1 6', 'RESPONSE 24 6 0')
        marked = ['LAND CLAIM true 24 1 0 6 0 0 0', *sample.splitlines(), 'LAND OWNED 24']
        measure(marked)
        high = [line.replace('24 1 0 6 ', '24 1 0 9007199254740992 ').replace(
            'RESPONSE 24 6 0', 'RESPONSE 24 9007199254740993 0') for line in marked]
        with self.assertRaises(ValueError):
            measure(high)
        for old, new in [('RESPONSE 24 6 0', 'RESPONSE 24 7 0'),
                         ('RESPONSE 24 6 0', 'RESPONSE 24 0 6'),
                         ('6 0 0 10 2', '6 0 0 10 -2'),
                         ('30 9 9', '48 1 -1'),
                         ('-1200 0 0 0 0 0 0', '-1200 0 0 0 1 0 0'),
                         ('24 4 2 0 48', '24 3 2 0 48')]:
            with self.subTest(new=new), self.assertRaises(ValueError):
                broken = [line.replace(old, new) for line in marked]
                self.assertNotEqual(broken, marked)
                measure(broken)

    def test_explicit_release_and_recontact(self):
        # The rig released control at 50828 and claimed the terrain again
        # at 52016. A gap is legal only between successful ownership events.
        b = TRACE.replace(' 24 ', ' 48 ').replace('10 8 6 4', '10 6 4 8').replace('0 8 0 0', '0 6 0 0')
        b = b.replace('0 6 0 0 0 1', '0 4 0 0 0 1').replace('0 16 0', '0 12 0')
        b = b.replace('0 10 2 30', '0 6 2 18').replace('2 0 48', '2 0 36')
        gap = TRACE.splitlines()[0].replace(' 24 ', ' 30 ')
        source = ['LAND CLAIM true 24 1 0 6 0 0 0', *TRACE.splitlines(), 'LAND OWNED 24', gap,
                  'LAND RETURN true 30 1', 'LAND CLAIM true 48 1 0 6 0 0 0', *b.splitlines(), 'LAND OWNED 48']
        source = [line.replace(' 1 6', ' 6 0') if line.startswith('LAND RESPONSE ') else line for line in source]
        result = measure(source)
        self.assertEqual((result.steps, result.exported, result.work), (2,8,84))
        for missing in ('RETURN', 'CLAIM true 48', 'OWNED 24', 'INPUT 30'):
            with self.assertRaises(ValueError):
                measure([line for line in source if missing not in line])
        with self.assertRaises(ValueError):
            measure([line.replace('RETURN true', 'RETURN false') for line in source])
