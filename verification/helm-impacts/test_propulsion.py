import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from propulsion import inventory


class PropulsionTest(unittest.TestCase):
    trace = [
        "HELMCHANGE 1 1 1 2 [SetBlock[cell=cell(-4, 3, 2), type=voidcraft:thruster, facing=Optional[SOUTH]]]",
        "HELMCHANGE 2 2 1 2 [SetBlock[cell=cell(5, 3, 2), type=voidcraft:thruster, facing=Optional[SOUTH]], "
        "SetBlock[cell=cell(6, 3, 2), type=voidcraft:thruster, facing=Optional[WEST]], "
        "SetBlock[cell=cell(5, 1, 1), type=voidcraft:lift_engine, facing=Optional[DOWN]]]",
    ]
    saved = ("-4,3,2=Block{voidcraft:thruster}[facing=south]\n"
             "6,3,2=Block{voidcraft:thruster}[facing=west]\n"
             "5,1,1=Block{voidcraft:lift_engine}[facing=down]\n")

    def compare(self, trace, text):
        with TemporaryDirectory() as root:
            path = Path(root) / 'census'
            path.write_text(text)
            return inventory(trace, path)

    def test_loss_of_all_reverse_thrusters_is_local_to_pilot(self):
        counts = self.compare(self.trace, self.saved)
        self.assertEqual({('1', 'thruster', 'north'): (1, 1),
                          ('2', 'thruster', 'north'): (1, 0),
                          ('2', 'thruster', 'east'): (1, 1),
                          ('2', 'lift_engine', 'up'): (1, 1)}, counts)

    def test_ambiguous_or_changed_evidence_fails(self):
        for trace in (self.trace[:1], self.trace * 2,
                      [s.replace('Optional[SOUTH]', 'Optional.empty') for s in self.trace]):
            with self.assertRaises(ValueError):
                self.compare(trace, self.saved)
        for text in ('', self.saved * 2, self.saved.replace('west', 'north'),
                     self.saved.replace('down', 'unknown'), self.saved.replace('lift_engine', 'thruster')):
            with self.assertRaises(ValueError):
                self.compare(self.trace, text)

    def test_missing_ship_or_ambiguous_direction_is_not_a_total_loss(self):
        for text in (self.saved.splitlines()[0], self.saved.replace('west', 'west,facing=east')):
            with self.assertRaises(ValueError):
                self.compare(self.trace, text)
