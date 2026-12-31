"""Check the actual published resources without launching a client."""
import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / 'modules'
RES = ROOT / 'voidcraft-client/src/main/resources/assets/voidcraft'

class Assets(unittest.TestCase):
    def test_item(self):
        recipe = ROOT / 'voidcraft-bootstrap/src/main/resources/data/voidcraft/recipes/annihilator.json'
        self.assertTrue(recipe.exists(), 'AX-07 has no recipe')
        obj = json.loads(recipe.read_text())
        self.assertEqual(obj['result']['item'], 'voidcraft:annihilator')
        self.assertIn('minecraft:command_block', str(obj['key']))
        self.assertNotIn('voidcraft:phaser_power_pack', str(obj['key']))
        self.assertEqual(json.loads((RES/'models/item/annihilator.json').read_text())['parent'],'builtin/entity')
        lang=json.loads((RES/'lang/en_us.json').read_text(encoding='utf8'))
        self.assertIn('item.voidcraft.annihilator',lang)
        self.assertIn('voidcraft.ax07.controls',lang)
        for mode in ['penetrator','scatter','heavy_beam','super_torpedo']:
            self.assertIn('voidcraft.ax07.mode.'+mode,lang)
    def test_player_variant(self):
        item = 'annihilator_player'
        lang = json.loads((RES/'lang/en_us.json').read_text(encoding='utf8'))
        self.assertIn('item.voidcraft.'+item, lang)
        self.assertNotEqual(lang['item.voidcraft.annihilator'], lang['item.voidcraft.'+item])
        self.assertEqual(json.loads((RES/'models/item'/f'{item}.json').read_text())['parent'], 'builtin/entity')
        data = ROOT/'voidcraft-bootstrap/src/main/resources/data/voidcraft/recipes'
        self.assertFalse(any('voidcraft:'+item in f.read_text(encoding='utf8') for f in data.rglob('*.json')))

    def test_pistol_has_an_open_sight(self):
        import struct
        data = (RES/'models/mesh/phaser_pistol.vmesh').read_bytes()
        lo_x, lo_y, lo_z, hi_x, hi_y, hi_z, count = struct.unpack_from('<6fI', data, 8)
        for i in range(count):
            x, y, z = struct.unpack_from('<3H', data, 44+i*13)
            pos = [16*(lo+(hi-lo)*v/65535) for lo, hi, v in
                   [(lo_x,hi_x,x),(lo_y,hi_y,y),(lo_z,hi_z,z)]]
            self.assertFalse(9.475 < pos[2] < 9.525 and 10.85 < pos[1] < 12.01
                             and 7.55 < pos[0] < 8.45, 'opaque lens covers the reticle')

    def test_sound_bank(self):
        table = json.loads((RES/'sounds.json').read_text())
        sounds=set()
        for mode in ['penetrator','scatter','heavy_beam','super_torpedo']:
            for action in ['fire','charge','impact','switch']:
                key='ax07.'+mode+'.'+action
                self.assertIn(key,table.keys() if key in table else [], key)
                data=(RES/('sounds/'+table[key]['sounds'][0].split(':')[1]+'.ogg')).read_bytes()
                self.assertTrue(data.startswith(b'OggS'))
                self.assertEqual(data[data.index(b'\x01vorbis')+11],1)
                sounds.add(data)
        self.assertEqual(len(sounds),16)
    def test_stress_effects(self):
        table=json.loads((RES/'sounds.json').read_text())
        for mode in ['penetrator','scatter','heavy_beam','super_torpedo']:
            cue='ax07.'+mode+'.cool'
            self.assertTrue(cue in table,cue)
            self.assertTrue((RES/('sounds/'+table[cue]['sounds'][0].split(':')[1]+'.ogg')).is_file())
        shader=(RES/'shaders/core/ax07.fsh').read_text()
        for uniform in ['Width','Intensity']:
            self.assertIn(uniform,shader)
    def test_shader(self):
        base=RES/'shaders/core'
        self.assertTrue((base/'ax07.json').is_file(),'missing AX07 world lighting shader')
        spec=json.loads((base/'ax07.json').read_text())
        for part,ext in [('vertex','.vsh'),('fragment','.fsh')]:
            self.assertTrue((base/(spec[part].split(':')[-1]+ext)).stat().st_size>120)
        self.assertIn('Depth',str(spec['samplers']))
if __name__=='__main__':
    unittest.main()
