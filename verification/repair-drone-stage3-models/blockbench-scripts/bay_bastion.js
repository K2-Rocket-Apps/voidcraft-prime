// USS BASTION 4x4 capital shaft bay (B-DB1..B-DB6), an airlock: lift cradle in the deck-6 maintenance hall,
// inner iris hatch at deckhead y 34, carved shaft y 34..38, segmented armoured outer door at y 39.
// Origin = centre of the 4x4 cradle footprint at the bottom of the deck cell (y 29): Stage 5's renderer offsets
// the anchor cell by half a block on X/Z. Hall = model y 16..80, iris = 80..96, shaft = 96..160, outer door = 160..176.
VD.reset();
const B = VD.box, MB = VD.mbox, O = VD.oct, MO = VD.moct, G = VD.group, MG = VD.mgroup;
const RISE = 106; // lift travel (platform top 21 -> 127, under the outer door with a stowed CAPITAL drone aboard)
G('root', [0, 0, 0]);
G('bay_frame', [0, 0, 0], 'root');
// ---- corner guide rails (hall floor to outer door), rail chase lights
B('deck_pad', 'bay_frame', [0, 17, 0], [60, 2, 60], 'cradle');
const guide = [];
for (const [x, z] of [[29, -29], [29, 29], [-29, 29], [-29, -29]]) {
  const sx = Math.sign(x), sz = Math.sign(z), id = (x > 0 ? 'e' : 'w') + (z > 0 ? 's' : 'n');
  B('rail_' + id, 'bay_frame', [x, 88, z], [3, 140, 3], 'metal');
  B('rail_' + id + '_foot', 'bay_frame', [x, 19.5, z], [5, 3, 5], 'hull2');
  B('rail_' + id + '_hazard', 'bay_frame', [x, 24, z], [3.3, 6, 3.3], 'hazard');
}
for (const y of [144, 128, 112]) for (const [x, z] of [[27.1, -29.8], [27.1, 29.8], [-27.1, 29.8], [-27.1, -29.8]]) {
  const n = 'guide_light_' + (guide.length + 1); guide.push(n); G(n, [x, y, z], 'bay_frame');
  B(n + '_lens', n, [x, y, z], [0.8, 1.8, 0.8], 'glow_green'); }
// rim lights on the hull skin around the outer door (ring order)
for (const [x, z] of [[-14, -35], [14, -35], [35, -14], [35, 14], [14, 35], [-14, 35], [-35, 14], [-35, -14]]) {
  const n = 'guide_light_' + (guide.length + 1); guide.push(n);
  B(n + '_housing', 'bay_frame', [x, 176.25, z], [3, 0.5, 3], 'dark'); G(n, [x, 176.5, z], 'bay_frame');
  B(n + '_lens', n, [x, 176.75, z], [2.2, 0.5, 2.2], 'glow_green'); }
const beacons = [];
for (const [x, z] of [[35, -35], [35, 35], [-35, 35], [-35, -35]]) { const n = 'beacon_' + (beacons.length + 1); beacons.push(n);
  O(n + '_base', 'bay_frame', [x, 176.4, z], 1.8, 0.8, 'y', 'dark'); G(n, [x, 176.8, z], 'bay_frame');
  B(n + '_reflector', n, [x, 178, z], [0.35, 2.0, 3.1], 'chrome'); G(n + '_lamp', [x, 176.8, z], n);
  B(n + '_dome', n + '_lamp', [x, 178, z], [2.3, 2.4, 2.3], 'glow_red'); }
const status = [];
for (const [x, z] of [[27.1, 29.8], [-27.1, -29.8]]) { const n = 'status_lamp_' + (x > 0 ? 'east' : 'west'); status.push(n);
  B(n + '_housing', 'bay_frame', [x * 1.02, 60, z], [1.2, 4.4, 2.6], 'dark'); G(n, [x * 0.99, 60, z], 'bay_frame');
  B(n + '_lens', n, [x * 0.99, 60, z], [0.5, 3.4, 2.0], 'glow_amber'); }
B('servicing_umbilical', 'bay_frame', [-31, 53, 10], [1.6, 54, 1.6], 'rubber');
B('umbilical_box', 'bay_frame', [-30.5, 26, 10], [3, 6, 5], 'hull2', { deco: 'text:PWR:#f0c21a' });
// ---- lift cradle
G('lift_platform', [0, 18, 0], 'bay_frame');
B('lift_plate', 'lift_platform', [0, 19.5, 0], [52, 3, 52], 'cradle');
B('lift_plate_under', 'lift_platform', [0, 17.6, 0], [40, 0.8, 40], 'dark');
MB('lift_hazard', 'lift_platform', [25.4, 21.1, 0], [1.2, 0.2, 52], 'hazard');
B('lift_hazard_n', 'lift_platform', [0, 21.1, -25.4], [49.6, 0.2, 1.2], 'hazard');
B('lift_hazard_s', 'lift_platform', [0, 21.1, 25.4], [49.6, 0.2, 1.2], 'hazard');
for (const [x, z] of [[1, 1], [1, -1], [-1, 1], [-1, -1]]) B('lift_carriage_' + (x > 0 ? 'e' : 'w') + (z > 0 ? 's' : 'n'), 'lift_platform', [x * 26.6, 21, z * 26.6], [4.2, 7, 4.2], 'hull2');
B('lift_pad', 'lift_platform', [0, 21.15, 2], [14, 0.3, 14], 'dark', { deco: 'text:B-DB:#f0c21a:up' });
const pads = [];
for (const [x, z] of [[-22, -22], [22, -22], [22, 22], [-22, 22]]) { const n = 'pad_light_' + (pads.length + 1); pads.push(n);
  G(n, [x, 21.2, z], 'lift_platform'); B(n + '_lens', n, [x, 21.3, z], [1.8, 0.3, 1.8], 'glow_green'); }
for (const [fr, z] of [['fore', -2], ['aft', 8]]) {
  MG('clamp_' + fr + '_{s}', [13.5, 21, z], 'lift_platform');
  MB('clamp_' + fr + '_base', 'clamp_' + fr + '_{s}', [14.6, 23, z], [3.6, 4, 5], 'armor');
  MB('clamp_' + fr + '_jaw', 'clamp_' + fr + '_{s}', [12.2, 25.4, z], [4.6, 1.6, 5], 'metal');
  MB('clamp_' + fr + '_pad', 'clamp_' + fr + '_{s}', [10.2, 24.6, z], [0.8, 1.8, 4.6], 'rubber');
  MO('clamp_' + fr + '_pivot', 'clamp_' + fr + '_{s}', [13.5, 21.8, z], 1.2, 5.2, 'z', 'dark');
}
MG('capture_guide_{s}', [24, 21, 0], 'lift_platform');
MB('capture_guide_post', 'capture_guide_{s}', [24, 30, 0], [3, 18, 4], 'armor');
MB('capture_guide_ram', 'capture_guide_{s}', [25.2, 28, -2.2], [0.8, 12, 0.8], 'chrome');
MB('capture_guide_light', 'capture_guide_{s}', [24, 33, -2.1], [0.8, 5, 0.2], 'glow_green');
MG('capture_guide_{s}_jaw', [24, 39, 0], 'capture_guide_{s}');
MO('capture_guide_knuckle', 'capture_guide_{s}_jaw', [24, 39, 0], 1.6, 4.4, 'z', 'dark');
MB('capture_guide_jaw_link', 'capture_guide_{s}_jaw', [24, 44, 0], [2.4, 10, 3], 'metal');
MB('capture_guide_pad', 'capture_guide_{s}_jaw', [22.8, 48.5, 0], [1.2, 3, 6], 'rubber');
// ---- inner iris hatch (deckhead, y 34): four armoured quadrants that unseal, twist and slide out diagonally
const iris = [];
for (const [x, z] of [[1, -1], [1, 1], [-1, 1], [-1, -1]]) { const n = 'iris_petal_' + (iris.length + 1); iris.push([n, x, z]);
  G(n, [x * 16, 88, z * 16], 'root');
  B(n + '_plate', n, [x * 16, 88, z * 16], [31.8, 15.2, 31.8], 'liner');
  B(n + '_hazard_x', n, [x * 16, 80.3, z * 0.9], [30, 0.4, 1.4], 'hazard');
  B(n + '_hazard_z', n, [x * 0.9, 80.3, z * 16], [1.4, 0.4, 30], 'hazard');
  B(n + '_rib', n, [x * 16, 80.2, z * 16], [3, 0.6, 26], 'metal', { rot: [0, 45 * x * z, 0] }); }
G('iris_seal', [0, 96.1, 0], 'root');
B('iris_seal_ring', 'iris_seal', [0, 96.1, 0], [6, 0.3, 6], 'glow_amber');
const ibolts = [];
for (const [x, z] of [[31, 0], [-31, 0], [0, 31], [0, -31]]) { const n = 'iris_bolt_' + (ibolts.length + 1); ibolts.push([n, x, z]);
  B(n + '_housing', 'bay_frame', [x * 1.03, 79, z * 1.03], [x ? 3 : 6, 2, z ? 3 : 6], 'dark'); G(n, [x, 79, z], 'bay_frame');
  B(n + '_pin', n, [x * 0.94, 79, z * 0.94], [x ? 4 : 1.2, 1.2, z ? 4 : 1.2], 'chrome'); }
// ---- segmented armoured outer door (y 39): two halves x two armoured slats, sliding east/west into the ring
const doorSegs = [];
for (const [half, k] of [['east', 1], ['west', -1]]) for (let j = 1; j <= 2; j++) {
  const n = 'outer_door_' + half + '_seg_' + j, xc = k * (j === 1 ? 8 : 24); doorSegs.push([n, k, j]);
  G(n, [xc, 168, 0], 'root');
  B(n + '_plate', n, [xc, 168, 0], [15.8, 15.2, 63.6], 'door');
  B(n + '_rib', n, [xc, 160.1, 0], [12, 0.8, 58], 'armor');
  B(n + '_runner_n', n, [xc, 160.2, -30.6], [14, 1.4, 1.6], 'dark');
  B(n + '_runner_s', n, [xc, 160.2, 30.6], [14, 1.4, 1.6], 'dark');
}
G('outer_door_seal', [0, 175.7, 0], 'outer_door_east_seg_1');
B('outer_door_seal_strip', 'outer_door_seal', [0.35, 175.7, 0], [0.5, 0.3, 56], 'glow_amber');
for (const [i, z] of [[1, -20], [2, 0], [3, 20]]) {
  B('bolt_housing_' + i, 'outer_door_east_seg_1', [2.6, 159.3, z], [4.2, 1.4, 2.6], 'dark');
  G('bolt_' + i, [0.5, 159.3, z], 'outer_door_east_seg_1');
  B('bolt_' + i + '_pin', 'bolt_' + i, [-0.7, 159.3, z], [3.2, 1.0, 1.0], 'chrome');
  B('bolt_receiver_' + i, 'outer_door_west_seg_1', [-2.6, 159.3, z], [1.6, 1.4, 2.6], 'dark');
}

// ---- animation state: obolt/odrop/oopen (outer), ibolt/idrop/iopen (iris), lift, clamp, capture
const sp = (r) => (t) => r * t;
const L = { unlock: 1.4, open: 2.5, cradle_raise: 5.0, cradle_release: 4.0, approach_lights: 1.6, cradle_capture: 1.4, clamp: 1.0, close: 7.4, power_up: 2.0, closed_idle: 4, fault_emergency: 1 };
const D = VD.bayDefaultAnims(L);
const UPOPEN = { lift: 1, obolt: 1, odrop: 1, oopen: 1 };
const anims = {
  closed_idle: D.closed_idle, power_up: D.power_up,
  unlock: { len: L.unlock, segs: [['ibolt', 1, 0, 0.6], ['idrop', 1, 0.5, 1.2]], lights: (t, l, s) => ({ status: 1, beacon: 0, spin: 0, guideFn: () => 0, seal: s.idrop }) },
  open: { len: L.open, start: { ibolt: 1, idrop: 1 }, segs: [['iopen', 1, 0, L.open]], lights: () => ({ status: 1, beacon: 0, spin: 0, guideFn: () => 0, seal: 1 }) },
  cradle_raise: { len: L.cradle_raise, start: { ibolt: 1, idrop: 1, iopen: 1 },
    segs: [['lift', 1, 0.2, 3.6], ['iopen', 0, 3.6, 4.5], ['idrop', 0, 4.5, 4.8], ['ibolt', 0, 4.7, 5.0]],
    lights: (t) => ({ status: 1, beacon: 0, spin: 0, seal: t > 4.5 ? 0 : 1, guideFn: (i, n) => (i < 12 ? (Math.abs(((t * 2) % 1) - (i >> 2) / 3) < 0.2 ? 1 : 0.06) : 0) }) },
  cradle_release: { len: L.cradle_release, start: { lift: 1 },
    segs: [['obolt', 1, 0, 0.5], ['odrop', 1, 0.4, 0.9], ['oopen', 1, 0.9, 3.3], ['clamp', 0, 3.3, 3.9]],
    lights: (t) => ({ status: 1, beacon: t < 3.3 ? 1 : 0, spin: sp(360)(t), seal: 1, guideFn: () => (t > 3.3 ? 1 : 0) }) },
  approach_lights: { len: L.approach_lights, loop: true, start: Object.assign({ clamp: 0 }, UPOPEN),
    lights: (t, l) => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: (i, n) => (i >= 12 ? VD.chase(8, l, t)(i - 12) : VD.chase(3, l, t, 0.3)(i >> 2)) }) },
  cradle_capture: { len: L.cradle_capture, start: Object.assign({ clamp: 0 }, UPOPEN), segs: [['capture', 1, 0, 0.9]],
    lights: () => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: () => 1 }) },
  clamp: { len: L.clamp, start: Object.assign({ clamp: 0, capture: 1 }, UPOPEN), segs: [['clamp', 1, 0, 0.5], ['capture', 0, 0.5, 1.0]],
    lights: (t, l) => ({ status: 1, beacon: 0, spin: 0, seal: 1, guideFn: () => Math.max(0, 1 - t / l) }) },
  close: { len: L.close, start: UPOPEN,
    segs: [['oopen', 0, 0, 2.2], ['odrop', 0, 2.2, 2.5], ['obolt', 0, 2.4, 2.8], ['ibolt', 1, 2.8, 3.1], ['idrop', 1, 3.0, 3.3], ['iopen', 1, 3.3, 4.4],
      ['lift', 0, 4.4, 6.4], ['iopen', 0, 6.4, 7.0], ['idrop', 0, 7.0, 7.2], ['ibolt', 0, 7.1, 7.4]],
    lights: (t) => ({ status: t > 7.0 ? 0.6 : 1, beacon: t < 2.5 ? 1 : 0, spin: sp(360)(t), seal: t < 2.5 ? 1 : 0, guideFn: () => 0 }) },
  fault_emergency: { len: 1, loop: true, segs: [0, 1, 2, 3].map((q) => ['obolt', q % 2 ? 0 : 0.6, q / 4, (q + 1) / 4]).concat([['lift', 0.008, 0, 0.12], ['lift', 0, 0.12, 0.3], ['lift', 0.008, 0.5, 0.62], ['lift', 0, 0.62, 0.8]]),
    lights: D.fault_emergency.lights },
};
VD.BAY = {
  id: params.id || 'drone_bay_bastion', order: VD.bayOrder, guide: guide.concat(pads), beacons, status, seals: ['iris_seal', 'outer_door_seal'], linear: ['beacon_'],
  closed: { obolt: 0, odrop: 0, oopen: 0, ibolt: 0, idrop: 0, iopen: 0, lift: 0, clamp: 1, capture: 0 }, anims,
  pose: (s, t) => {
    const p = {};
    for (const [n, k, j] of doorSegs) { const u = Math.max(0, Math.min(1, (s.oopen - (j === 1 ? 0.2 : 0)) / 0.8)); p[n] = { position: [k * 32.4 * u, -0.5 * s.odrop, 0] }; }
    for (let i = 1; i <= 3; i++) p['bolt_' + i] = { position: [2.6 * s.obolt, 0, 0] };
    for (const [n, x, z] of iris) p[n] = { position: [x * 32.4 * s.iopen, -0.6 * s.idrop, z * 32.4 * s.iopen], rotation: [0, 12 * Math.sin(Math.PI * s.iopen) * (x * z), 0] };
    for (const [n, x, z] of ibolts) p[n] = { position: [Math.sign(x) * 2.4 * s.ibolt, 0, Math.sign(z) * 2.4 * s.ibolt] };
    p.lift_platform = { position: [0, RISE * s.lift, 0] };
    for (const fr of ['fore', 'aft']) { p['clamp_' + fr + '_right'] = { rotation: [0, 0, -55 * (1 - s.clamp)] }; p['clamp_' + fr + '_left'] = { rotation: [0, 0, 55 * (1 - s.clamp)] }; }
    p.capture_guide_right = { rotation: [0, 0, 15 * s.capture] }; p.capture_guide_left = { rotation: [0, 0, -15 * s.capture] };
    p.capture_guide_right_jaw = { rotation: [0, 0, 25 * s.capture] }; p.capture_guide_left_jaw = { rotation: [0, 0, -25 * s.capture] };
    const q = VD.bayLightPose(p, s, t);
    q.iris_seal = { scale: [Math.max(0, (s.status == null ? 0.6 : s.status) * (1 - s.idrop)), 1, Math.max(0, (s.status == null ? 0.6 : s.status) * (1 - s.idrop))] };
    q.outer_door_seal = { scale: [Math.max(0, (s.status == null ? 0.6 : s.status) * (1 - s.odrop)), 1, Math.max(0, (s.status == null ? 0.6 : s.status) * (1 - s.odrop))] };
    return q;
  },
};
Canvas.updateAll();
return { cubes: Cube.all.length, groups: Group.all.length };
