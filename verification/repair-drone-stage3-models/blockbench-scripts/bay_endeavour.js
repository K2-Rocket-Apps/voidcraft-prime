// ENDEAVOUR-family 3x3 dorsal roof bay (E-DB1 on Endeavour, Endeavour 2, Endeavour 3).
// Model origin = bottom centre of the cradle-deck cell (deck y = 1); compartment = model y 16..64 (cells y 2..4);
// outer door = model y 64..80 (cell y 5). Doors slide fore/aft into the hull; the server owns seal/collision.
VD.reset();
const B = VD.box, MB = VD.mbox, O = VD.oct, MO = VD.moct, G = VD.group, MG = VD.mgroup;
const TH0 = 4.3, TH1 = 23.6, SL = 40; // scissor link angle (closed / raised) and length
G('root', [0, 0, 0]);
G('bay_frame', [0, 0, 0], 'root');
// doors: two leaves of three armoured slats each
for (const [side, k] of [['south', 1], ['north', -1]]) {
  G('door_' + side, [0, 72, k * 12], 'root');
  for (let j = 1; j <= 3; j++) {
    const zc = k * ((j - 1) * 8 + 4), bn = 'door_' + side + '_seg_' + j;
    G(bn, [0, 72, zc], 'door_' + side);
    B(bn + '_plate', bn, [0, 72, zc], [47.6, 15.2, 7.9], 'door');
    B(bn + '_rib', bn, [0, 64.0, zc], [43, 1.0, 2.2], 'metal');
    MB(bn + '_runner', bn, [22.6, 64.2, zc], [1.6, 1.4, 6.6], 'dark');
  }
  G('door_' + side + '_seal', [0, 79.7, k * 0.35], 'door_' + side + '_seg_1');
  B('door_' + side + '_seal_strip', 'door_' + side + '_seal', [0, 79.7, k * 0.35], [40, 0.3, 0.5], 'glow_amber');
}
// locking bolts on the north leaf, receivers on the south leaf
for (const [i, x] of [[1, -15], [2, -5], [3, 5], [4, 15]]) {
  B('bolt_housing_' + i, 'door_north_seg_1', [x, 63.3, -2.6], [2.6, 1.4, 4.2], 'dark');
  G('bolt_' + i, [x, 63.3, -0.5], 'door_north_seg_1');
  B('bolt_' + i + '_pin', 'bolt_' + i, [x, 63.3, 0.7], [1.0, 1.0, 3.2], 'chrome');
  B('bolt_receiver_' + i, 'door_south_seg_1', [x, 63.3, 2.6], [2.6, 1.4, 1.6], 'dark');
}
// aperture coaming (compartment ceiling edge) with hazard lips
B('coaming_north', 'bay_frame', [0, 61.2, -22.6], [48, 1.6, 2.8], 'hull2');
B('coaming_south', 'bay_frame', [0, 61.2, 22.6], [48, 1.6, 2.8], 'hull2');
MB('coaming', 'bay_frame', [22.6, 61.2, 0], [2.8, 1.6, 42.4], 'hull2');
B('coaming_hazard_north', 'bay_frame', [0, 60.0, -21.1], [42, 0.6, 0.3], 'hazard');
B('coaming_hazard_south', 'bay_frame', [0, 60.0, 21.1], [42, 0.6, 0.3], 'hazard');
// wall status lamps + conduit tie-in box
MB('status_housing', 'bay_frame', [23.3, 56, 0], [1.4, 3.4, 4.4], 'dark');
MG('status_lamp_{s}', [22.5, 56, 0], 'bay_frame');
MB('status_lens', 'status_lamp_{s}', [22.5, 56, 0], [0.5, 2.4, 3.4], 'glow_amber');
B('power_box', 'bay_frame', [18, 20, 21.5], [6, 4, 3], 'hull2', { deco: 'text:PWR:#f0c21a' });
B('power_conduit', 'bay_frame', [18, 18.6, 15.5], [2, 1.2, 9], 'metal');
// cradle base + scissor lift
B('cradle_base', 'bay_frame', [0, 17, 0], [44, 2, 44], 'cradle');
MB('scissor_track', 'bay_frame', [12, 18.4, 0], [5, 0.8, 42], 'metal');
const hc = (th) => SL * Math.sin(th * Math.PI / 180);
const cy0 = 18 + 1 + hc(TH0) / 2;
MG('scissor_{s}', [12, cy0, 0], 'bay_frame');
MG('scissor_{s}_a', [11.2, cy0, 0], 'scissor_{s}', [TH0, 0, 0]);
MG('scissor_{s}_b', [12.8, cy0, 0], 'scissor_{s}', [-TH0, 0, 0]);
MB('scissor_link_a', 'scissor_{s}_a', [11.2, cy0, 0], [1.5, 2, SL], 'metal');
MB('scissor_link_b', 'scissor_{s}_b', [12.8, cy0, 0], [1.5, 2, SL], 'metal');
MO('scissor_pin', 'scissor_{s}', [12, cy0, 0], 1.1, 4.4, 'x', 'dark');
const py0 = 18 + hc(TH0) + 2;
G('cradle_platform', [0, py0, 0], 'bay_frame');
B('platform_plate', 'cradle_platform', [0, py0 + 1, 0], [40, 2, 40], 'cradle');
MB('platform_hazard', 'cradle_platform', [19.4, py0 + 2.1, 0], [1.2, 0.2, 40], 'hazard');
B('platform_hazard_north', 'cradle_platform', [0, py0 + 2.1, -19.4], [37.6, 0.2, 1.2], 'hazard');
B('platform_hazard_south', 'cradle_platform', [0, py0 + 2.1, 19.4], [37.6, 0.2, 1.2], 'hazard');
B('platform_pad', 'cradle_platform', [0, py0 + 2.15, 0], [12, 0.3, 12], 'dark', { deco: 'text:E-DB1:#f0c21a:up' });
MB('platform_skirt', 'cradle_platform', [19.6, py0 - 0.8, 0], [0.8, 2, 38], 'hull2');
const pads = [];
for (const [x, z] of [[-16, -16], [16, -16], [16, 16], [-16, 16]]) { const n = 'pad_light_' + (pads.length + 1); pads.push(n);
  G(n, [x, py0 + 2.2, z], 'cradle_platform'); B(n + '_lens', n, [x, py0 + 2.1, z], [1.6, 0.3, 1.6], 'glow_green'); }
// skid clamps
for (const [fr, z] of [['fore', -8], ['aft', 9]]) {
  MG('clamp_' + fr + '_{s}', [13, py0 + 2, z], 'cradle_platform');
  MB('clamp_' + fr + '_base', 'clamp_' + fr + '_{s}', [14, py0 + 3.5, z], [3, 3, 4], 'hull2');
  MB('clamp_' + fr + '_jaw', 'clamp_' + fr + '_{s}', [12.0, py0 + 5.4, z], [4, 1.2, 4], 'metal');
  MB('clamp_' + fr + '_pad', 'clamp_' + fr + '_{s}', [10.4, py0 + 4.7, z], [0.8, 1.4, 3.6], 'rubber');
}
// capture guides (port/starboard): hinged post + pivoting padded head
MG('capture_guide_{s}', [21.5, py0 + 2, 0], 'cradle_platform');
MB('capture_guide_post', 'capture_guide_{s}', [21.5, py0 + 8, 0], [1.6, 12, 3], 'hull2');
MB('capture_guide_hinge', 'capture_guide_{s}', [21.5, py0 + 2.2, 0], [2.4, 1.6, 4], 'dark');
MB('capture_guide_light', 'capture_guide_{s}', [21.5, py0 + 10, -1.6], [0.6, 4, 0.2], 'glow_green');
MG('capture_guide_{s}_jaw', [21.5, py0 + 14, 0], 'capture_guide_{s}');
MO('capture_guide_knuckle', 'capture_guide_{s}_jaw', [21.5, py0 + 14, 0], 1.0, 3.2, 'z', 'dark');
MB('capture_guide_jaw_link', 'capture_guide_{s}_jaw', [21.5, py0 + 15.6, 0], [1.3, 3.2, 2.4], 'metal');
MB('capture_guide_pad', 'capture_guide_{s}_jaw', [20.6, py0 + 16.6, 0], [0.8, 2.6, 6], 'rubber');
// approach / guide lights on the hull skin around the aperture (ring order) + corner beacons
const ring = [];
for (const x of [-16, 0, 16]) ring.push([x, -25.6]);
for (const z of [-16, 0, 16]) ring.push([25.6, z]);
for (const x of [16, 0, -16]) ring.push([x, 25.6]);
for (const z of [16, 0, -16]) ring.push([-25.6, z]);
const guide = [];
ring.forEach(([x, z], i) => { const n = 'guide_light_' + (i + 1); guide.push(n);
  B(n + '_housing', 'bay_frame', [x, 80.25, z], [2.6, 0.5, 2.6], 'dark'); G(n, [x, 80.5, z], 'bay_frame');
  B(n + '_lens', n, [x, 80.7, z], [1.8, 0.4, 1.8], 'glow_green'); });
const beacons = [];
for (const [x, z] of [[27.5, -27.5], [27.5, 27.5], [-27.5, 27.5], [-27.5, -27.5]]) { const n = 'beacon_' + (beacons.length + 1); beacons.push(n);
  O(n + '_base', 'bay_frame', [x, 80.35, z], 1.5, 0.7, 'y', 'dark'); G(n, [x, 80.7, z], 'bay_frame');
  B(n + '_reflector', n, [x, 81.7, z], [0.3, 1.6, 2.6], 'chrome'); G(n + '_lamp', [x, 80.7, z], n);
  B(n + '_dome', n + '_lamp', [x, 81.7, z], [1.9, 2.0, 1.9], 'glow_red'); }

VD.BAY = {
  id: params.id || 'drone_bay_endeavour', order: VD.bayOrder, guide: guide.concat(pads), beacons, status: ['status_lamp_right', 'status_lamp_left'],
  seals: ['door_north_seal', 'door_south_seal'], linear: ['beacon_'],
  closed: { bolt: 0, drop: 0, open: 0, lift: 0, clamp: 1, capture: 0 },
  anims: VD.bayDefaultAnims(),
  pose: (s, t) => {
    const p = {}, segD = [0.3, 0.15, 0]; // inner slat leaves last
    for (const [side, k] of [['south', 1], ['north', -1]]) for (let j = 1; j <= 3; j++) {
      const u = Math.max(0, Math.min(1, (s.open - segD[j - 1]) / 0.7));
      p['door_' + side + '_seg_' + j] = { position: [0, -0.4 * s.drop, k * 24.5 * u] };
    }
    for (let i = 1; i <= 4; i++) p['bolt_' + i] = { position: [0, 0, -2.6 * s.bolt] };
    const th = TH0 + (TH1 - TH0) * s.lift, dh = hc(th) - hc(TH0);
    for (const sd of ['right', 'left']) { p['scissor_' + sd] = { position: [0, dh / 2, 0] };
      p['scissor_' + sd + '_a'] = { rotation: [th - TH0, 0, 0] }; p['scissor_' + sd + '_b'] = { rotation: [-(th - TH0), 0, 0] }; }
    p.cradle_platform = { position: [0, dh, 0] };
    for (const fr of ['fore', 'aft']) { p['clamp_' + fr + '_right'] = { rotation: [0, 0, -55 * (1 - s.clamp)] }; p['clamp_' + fr + '_left'] = { rotation: [0, 0, 55 * (1 - s.clamp)] }; }
    p.capture_guide_right = { rotation: [0, 0, 12 * s.capture] }; p.capture_guide_left = { rotation: [0, 0, -12 * s.capture] };
    p.capture_guide_right_jaw = { rotation: [0, 0, 22 * s.capture] }; p.capture_guide_left_jaw = { rotation: [0, 0, -22 * s.capture] };
    return VD.bayLightPose(p, s, t);
  },
};
Canvas.updateAll();
return { cubes: Cube.all.length, groups: Group.all.length };
