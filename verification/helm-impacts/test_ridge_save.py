import unittest
from ridge_save import verify


class SaveTest(unittest.TestCase):
    # The chunk extends beneath the lower edge of the old Y=86 census.
    # Air below that edge cannot be inferred from absence in the dump.
    trace = ['LAND HULL -100 12 1 Block{a}', 'LAND HULL -100 13 1 Block{b}',
             'LAND EDIT 7 0 1 420 -100 12 1 Block{a}', 'LAND PERMITTED 0',
             'LAND EDIT 5 1 0 314 -2175 86 -2630 Block{dirt}']
    census = ['chunk -7 0', '-100,13,1=Block{b}', 'chunk -136 -165']
    region = (-2216,86,-2736,-2128,178,-2352)

    def test_negative_chunk_and_noncontiguous_receipts(self):
        self.assertEqual(verify(self.trace, self.census, self.region), (1,1))

    def test_missing_evidence(self):
        for dump in (self.census[:-1], self.census[::2], self.census+['-2175,86,-2630=Block{stone}'],
                     self.census+['-100,12,1=Block{a}']):
            with self.assertRaises(ValueError):
                verify(self.trace, dump, self.region)
        for rows in (self.trace+ self.trace[-1:], self.trace[:-2]+self.trace[-1:],
                     [s.replace(' 86 ', ' 85 ') for s in self.trace],
                     [s.replace(' 1 420 ', ' 2 420 ') for s in self.trace]):
            with self.assertRaises(ValueError):
                verify(rows, self.census, self.region)
