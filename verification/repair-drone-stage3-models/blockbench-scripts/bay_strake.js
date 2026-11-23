// USS STRAKE compact blade-wing bay (S-DB1 port, S-DB2 starboard = same model turned 180 deg about Y).
// Origin = bottom centre of the cradle-deck cell (wing deck y = 2); compartment = model y 16..64 (cells y 3..5);
// door = model y 64..80 (wing skin y = 6). +X = outboard. Hull-matched leaves retract sideways under the wing skin;
// an articulated parallelogram cradle swings the drone up and aft. The server owns seal/collision.
VD.reset();
const B = VD.box, MB = VD.mbox, O = VD.oct, MO = VD.moct, G = VD.group, MG = VD.mgroup;
const LL = 16, T0 = 12, T1 = 60, PZ = [9.65, 21.65], PY = 19.5; // cradle links: length, angles, pivots
G('root', [0, 0, 0]);
G('bay_frame', [0, 0, 0], 'root');
// hull-matched retractable leaves
for (const [side, k] of [['outboard', 1], ['inboard', -1]]) {
  const d = 'door_' + side;
  G(d, [k * 12, 72, 0], 'root');
  B(d + '_plate', d, [k * 12, 72, 0], [23.8, 15.2, 47.6], 'door');
  B(d + '_marking', d, [k * 5, 79.6, 0], [2.2, 0.3, 46], 'marking');
  B(d + '_marking_thin', d, [k * 8.6, 79.6, 0], [0.8, 0.3, 46], 'marking');
  for (const z of [-15, 0, 15]) B(d + '_rib_' + (z + 15), d, [k * 12, 64.0, z], [21, 1.0, 2.2], 'metal');
  B(d + '_runner_fore', d, [k * 12, 64.2, -22.6], [21, 1.4, 1.6], 'dark');
  B(d + '_runner_aft', d, [k * 12, 64.2, 22.6], [21, 1.4, 1.6], 'dark');
  G(d + '_seal', [k * 0.35, 79.7, 0], d);
  B(d + '_seal_strip', d + '_seal', [k * 0.35, 79.7, 0], [0.5, 0.3, 40], 'glow_amber');
}
for (const [i, z] of [[1, -14], [2, 0], [3, 14]]) {
  B('bolt_housing_' + i, 'door_outboard', [2.6, 63.3, z], [4.2, 1.4, 2.6], 'dark');
  G('bolt_' + i, [0.5, 63.3, z], 'door_outboard');
  B('bolt_' + i + '_pin', 'bolt_' + i, [-0.7, 63.3, z], [3.2, 1.0, 1.0], 'chrome');
  B('bolt_receiver_' + i, 'door_inboard', [-2.6, 63.3, z], [1.6, 1.4, 2.6], 'dark');
}
// coaming (leaves ride over the fore/aft edges), wall lamps, power spur
B('coaming_fore', 'bay_frame', [0, 61.2, -22.6], [48, 1.6, 2.8], 'hull2');
B('coaming_aft', 'bay_frame', [0, 61.2, 22.6], [48, 1.6, 2.8], 'hull2');
MB('coaming_side', 'bay_frame', [22.6, 61.2, 0], [2.8, 1.6, 42.4], 'hull2');
MB('coaming_hazard', 'bay_frame', [21.1, 60.0, 0], [0.3, 0.6, 42], 'hazard');
for (const [n, z] of [['fore', -1], ['aft', 1]]) {
  B('status_housing_' + n, 'bay_frame', [0, 56, z * 23.3], [4.4, 3.4, 1.4], 'dark');
  G('status_lamp_' + n, [0, 56, z * 22.5], 'bay_frame');
  B('status_lens_' + n, 'status_lamp_' + n, [0, 56, z * 22.5], [3.4, 2.4, 0.5], 'glow_amber');
}
B('power_spur', 'bay_frame', [-18, 20, 21.6], [6, 4, 2.8], 'hull2', { deco: 'text:PWR:#f0c21a' });
// articulated parallelogram cradle
B('cradle_base', 'bay_frame', [0, 17, 0], [34, 2, 46], 'cradle');
MB('cradle_base_rail', 'bay_frame', [13, 18.4, 13], [3.2, 0.8, 20], 'metal');
const tipY = PY + LL * Math.sin(T0 * Math.PI / 180), tipZ = (pz) => pz - LL * Math.cos(T0 * Math.PI / 180);
for (const [n, pz] of [['a', PZ[0]], ['b', PZ[1]]]) {
  MB('cradle_pivot_' + n, 'bay_frame', [13, PY - 0.4, pz], [3.4, 2.6, 2.6], 'dark');
  MG('cradle_link_{s}_' + n, [13, PY, pz], 'bay_frame', [T0, 0, 0]);
  MB('cradle_link_' + n + '_bar', 'cradle_link_{s}_' + n, [13, PY, pz - LL / 2], [1.8, 1.6, LL], 'metal');
  MB('cradle_link_' + n + '_armor', 'cradle_link_{s}_' + n, [13, PY + 1.0, pz - LL / 2], [2.2, 0.4, LL - 3], 'hull2');
  MO('cradle_link_' + n + '_hub', 'cradle_link_{s}_' + n, [13, PY, pz], 1.2, 2.6, 'x', 'dark');
}
G('cradle_platform', [0, tipY, 0], 'bay_frame');
B('platform_plate', 'cradle_platform', [0, tipY + 1.8, 0], [30, 2, 30], 'cradle');
for (const z of [tipZ(PZ[0]), tipZ(PZ[1])]) { MB('platform_bracket_' + (z > 0 ? 'aft' : 'fore'), 'cradle_platform', [13, tipY + 0.4, z], [1.8, 1.6, 2.4], 'hull2');
  MO('platform_knuckle_' + (z > 0 ? 'aft' : 'fore'), 'cradle_platform', [13, tipY, z], 1.0, 2.4, 'x', 'dark'); }
MB('platform_hazard', 'cradle_platform', [14.4, tipY + 2.9, 0], [1.2, 0.2, 30], 'hazard');
B('platform_hazard_fore', 'cradle_platform', [0, tipY + 2.9, -14.4], [27.6, 0.2, 1.2], 'hazard');
B('platform_hazard_aft', 'cradle_platform', [0, tipY + 2.9, 14.4], [27.6, 0.2, 1.2], 'hazard');
B('platform_pad', 'cradle_platform', [0, tipY + 2.95, 0], [10, 0.3, 10], 'dark', { deco: 'text:S-DB:#f0c21a:up' });
const py = tipY + 2.8, pads = [];
for (const [x, z] of [[-11.5, -11.5], [11.5, -11.5], [11.5, 11.5], [-11.5, 11.5]]) { const n = 'pad_light_' + (pads.length + 1); pads.push(n);
  G(n, [x, py + 0.2, z], 'cradle_platform'); B(n + '_lens', n, [x, py + 0.1, z], [1.4, 0.3, 1.4], 'glow_green'); }
for (const [fr, z] of [['fore', -6], ['aft', 6]]) {
  MG('clamp_' + fr + '_{s}', [9, py, z], 'cradle_platform');
  MB('clamp_' + fr + '_base', 'clamp_' + fr + '_{s}', [9.6, py + 1.2, z], [2, 2.4, 3], 'hull2');
  MB('clamp_' + fr + '_jaw', 'clamp_' + fr + '_{s}', [7.8, py + 2.6, z], [3, 1, 3], 'metal');
  MB('clamp_' + fr + '_pad', 'clamp_' + fr + '_{s}', [6.6, py + 2.0, z], [0.6, 1.2, 2.6], 'rubber');
}
MG('capture_guide_{s}', [14.8, py, 0], 'cradle_platform');
MB('capture_guide_post', 'capture_guide_{s}', [14.8, py + 5, 0], [1.4, 10, 2.6], 'hull2');
MB('capture_guide_hinge', 'capture_guide_{s}', [14.8, py + 0.6, 0], [2.2, 1.4, 3.4], 'dark');
MB('capture_guide_light', 'capture_guide_{s}', [14.8, py + 6, -1.4], [0.5, 3.4, 0.2], 'glow_green');
MG('capture_guide_{s}_jaw', [14.8, py + 10, 0], 'capture_guide_{s}');
MO('capture_guide_knuckle', 'capture_guide_{s}_jaw', [14.8, py + 10, 0], 0.9, 2.8, 'z', 'dark');
MB('capture_guide_jaw_link', 'capture_guide_{s}_jaw', [14.8, py + 11.4, 0], [1.1, 2.8, 2.0], 'metal');
MB('capture_guide_pad', 'capture_guide_{s}_jaw', [14.0, py + 12.4, 0], [0.7, 2.2, 5], 'rubber');
// running/guide lights along the wing skin (fore -> aft chase) + two beacons
const lamps = [];
for (const z of [-18, -6, 6, 18]) for (const x of [25.6, -25.6]) lamps.push([x, z]);
lamps.unshift([10, -25.6], [-10, -25.6]); lamps.push([10, 25.6], [-10, 25.6]);
const guide = [];
lamps.forEach(([x, z], i) => { const n = 'guide_light_' + (i + 1); guide.push(n);
  B(n + '_housing', 'bay_frame', [x, 80.25, z], [2.6, 0.5, 2.6], 'dark'); G(n, [x, 80.5, z], 'bay_frame');
  B(n + '_lens', n, [x, 80.7, z], [1.8, 0.4, 1.8], 'glow_green'); });
const beacons = [];
for (const [x, z] of [[27.5, -27.5], [-27.5, 27.5]]) { const n = 'beacon_' + (beacons.length + 1); beacons.push(n);
  O(n + '_base', 'bay_frame', [x, 80.35, z], 1.5, 0.7, 'y', 'dark'); G(n, [x, 80.7, z], 'bay_frame');
  B(n + '_reflector', n, [x, 81.7, z], [0.3, 1.6, 2.6], 'chrome'); G(n + '_lamp', [x, 80.7, z], n);
  B(n + '_dome', n + '_lamp', [x, 81.7, z], [1.9, 2.0, 1.9], 'glow_red'); }

const rad = Math.PI / 180;
VD.BAY = {
  id: params.id || 'drone_bay_strake', order: VD.bayOrder, guide: guide.concat(pads), beacons, status: ['status_lamp_fore', 'status_lamp_aft'],
  seals: ['door_outboard_seal', 'door_inboard_seal'], linear: ['beacon_'],
  closed: { bolt: 0, drop: 0, open: 0, lift: 0, clamp: 1, capture: 0 },
  anims: VD.bayDefaultAnims({ open: 2.2, cradle_raise: 2.4 }),
  pose: (s, t) => {
    const p = {};
    const uo = Math.max(0, Math.min(1, s.open / 0.85)), ui = Math.max(0, Math.min(1, (s.open - 0.15) / 0.85));
    p.door_outboard = { position: [24.6 * uo, -0.4 * s.drop, 0] };
    p.door_inboard = { position: [-24.6 * ui, -0.4 * s.drop, 0] };
    for (let i = 1; i <= 3; i++) p['bolt_' + i] = { position: [2.6 * s.bolt, 0, 0] };
    const th = T0 + (T1 - T0) * s.lift;
    for (const sd of ['right', 'left']) for (const n of ['a', 'b']) p['cradle_link_' + sd + '_' + n] = { rotation: [th - T0, 0, 0] };
    p.cradle_platform = { position: [0, LL * (Math.sin(th * rad) - Math.sin(T0 * rad)), LL * (Math.cos(T0 * rad) - Math.cos(th * rad))] };
    for (const fr of ['fore', 'aft']) { p['clamp_' + fr + '_right'] = { rotation: [0, 0, -50 * (1 - s.clamp)] }; p['clamp_' + fr + '_left'] = { rotation: [0, 0, 50 * (1 - s.clamp)] }; }
    p.capture_guide_right = { rotation: [0, 0, 14 * s.capture] }; p.capture_guide_left = { rotation: [0, 0, -14 * s.capture] };
    p.capture_guide_right_jaw = { rotation: [0, 0, 24 * s.capture] }; p.capture_guide_left_jaw = { rotation: [0, 0, -24 * s.capture] };
    return VD.bayLightPose(p, s, t);
  },
};
Canvas.updateAll();
return { cubes: Cube.all.length, groups: Group.all.length };
