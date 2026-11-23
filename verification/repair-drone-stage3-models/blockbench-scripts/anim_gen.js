// Shared GeckoLib animation generator for the repair drone classes.
// Rotation convention verified in this Blockbench: an arm pointing -z rises with +rx; +ry swings its
// tip toward -x; position is in model units. Every state is keyed from real bone poses.
const C = VD.CFG, id = C.id, T = {};
const A = (n) => 'animation.' + id + '.' + n;
const add = (tr, bone, ch, keys) => { if (!bone) return; tr[bone] = tr[bone] || {}; tr[bone][ch] = (tr[bone][ch] || []).concat(keys); };
const k = (t, v, i) => [t, v, i || 'catmullrom'];
const lin = (t, v) => [t, v, 'linear'];
const step = (t, v) => [t, v, 'step'];
const sideK = (s) => (s === 'right' ? 1 : -1);
const AP = (a) => (a.name || 'arm_' + a.side) + '_';
const AK = (a) => (a.k != null ? a.k : sideK(a.side));
// arm pose: [upperRx, foreRx, wristRx, outYaw, wristRoll]
const P = Object.assign({ FOLD: [8, -165, 20, 0, 0], READY: [-6, -40, 30, 4, 0], WORK: [-28, 14, 18, 8, 0] }, C.armPoses || {});
function armAt(tr, arm, t, pose, interp) {
  const s = AK(arm), b = AP(arm);
  if (arm.off) { const f = Math.max(0, Math.min(1, (-pose[1] - 20) / 145)); pose = pose.map((v, i) => v + f * (arm.off[i] || 0)); }
  add(tr, b + 'shoulder', 'rotation', [k(t, [0, -pose[3] * s, 0], interp)]);
  add(tr, b + 'upper', 'rotation', [k(t, [pose[0], 0, 0], interp)]);
  add(tr, b + 'fore', 'rotation', [k(t, [pose[1], 0, 0], interp)]);
  add(tr, b + 'wrist', 'rotation', [k(t, [pose[2], 0, (pose[4] || 0) * s], interp)]);
}
const arms = (tr, t, pose, interp) => C.arms.forEach((a) => armAt(tr, a, t, pose, interp));
function thr(tr, t, rx, flame, interp, jitter) {
  C.thrusters.forEach((th, i) => {
    const j = jitter ? jitter * (i % 2 ? 1 : -1) : 0;
    add(tr, th.bone, 'rotation', [k(t, [rx + j, 0, 0], interp)]);
    add(tr, th.flame, 'scale', [k(t, [1, flame, 1], interp)]);
  });
  if (C.rear) add(tr, C.rear.flame, 'scale', [k(t, [1, 1, Math.max(0.05, flame * (C.rear.gain || 1))], interp)]);
}
function pylons(tr, t, deg, interp) { (C.pylons || []).forEach((p) => add(tr, p, 'rotation', [k(t, [0, 0, deg * sideK(p.includes('left') ? 'left' : 'right')], interp)])); }
function skids(tr, t, deg, interp) { (C.skids || []).forEach((p) => add(tr, p, 'rotation', [k(t, [0, 0, -deg * sideK(p.includes('left') ? 'left' : 'right')], interp)])); }
function hatches(tr, t, deg, interp) { (C.hatches || []).forEach((p) => add(tr, p, 'rotation', [k(t, [0, 0, deg * sideK(p.includes('left') ? 'left' : 'right')], interp)])); }
function tips(tr, t, sc, interp) { (C.tips || []).forEach((p) => add(tr, p, 'scale', [k(t, [sc, sc, sc], interp)])); }
const body = (tr, t, pos, rot, interp) => { add(tr, 'body', 'position', [k(t, pos, interp)]); add(tr, 'body', 'rotation', [k(t, rot, interp)]); };
const eye = (tr, t, rot, sc, interp) => { add(tr, C.eye, 'rotation', [k(t, rot, interp)]); if (sc != null) add(tr, C.iris, 'scale', [k(t, [sc, sc, 1], interp)]); };
const latch = (tr, t, y, twist, interp) => { add(tr, C.latch, 'position', [k(t, [0, y, 0], interp)]); add(tr, C.latch, 'rotation', [k(t, [0, twist, 0], interp)]); };
const ant = (tr, t, y, rx, interp) => { if (C.antenna) { add(tr, C.antenna, 'position', [k(t, [0, y, 0], interp)]); add(tr, C.antenna, 'rotation', [k(t, [rx, 0, 0], interp)]); } };
const PY = C.pylonFold == null ? 35 : C.pylonFold, SK = C.skidFold == null ? 55 : C.skidFold;
const docked = (tr, t) => { arms(tr, t, P.FOLD); pylons(tr, t, PY); skids(tr, t, 0); hatches(tr, t, 0); thr(tr, t, 0, 0.05); tips(tr, t, 0.2); latch(tr, t, 0, 0); };

// 1 docked_idle
{ const tr = {}; docked(tr, 0); docked(tr, 4);
  body(tr, 0, [0, 0, 0], [0, 0, 0]); body(tr, 2, [0, -0.06, 0], [0.4, 0, 0]); body(tr, 4, [0, 0, 0], [0, 0, 0]);
  eye(tr, 0, [0, 0, 0], 0.8); eye(tr, 1.2, [-4, 7, 0], 0.62); eye(tr, 2.6, [-4, -7, 0], 0.8); eye(tr, 4, [0, 0, 0], 0.8);
  ant(tr, 0, -0.7, 0); ant(tr, 2, -0.7, 4); ant(tr, 4, -0.7, 0);
  T.docked_idle = [4, 'loop', tr]; }
// 2 startup
{ const tr = {}; docked(tr, 0);
  eye(tr, 0, [0, 0, 0], 0.05); eye(tr, 0.35, [0, 0, 0], 1.35); eye(tr, 0.6, [0, 0, 0], 0.9); eye(tr, 1.1, [6, 18, 0], 1);
  eye(tr, 1.7, [2, -18, 0], 1); eye(tr, 2.5, [0, 0, 0], 1);
  ant(tr, 0, -0.7, 0); ant(tr, 0.8, 0.1, -6); ant(tr, 1.1, 0, 0);
  pylons(tr, 0.7, PY); pylons(tr, 1.45, -5); pylons(tr, 1.7, 0);
  thr(tr, 0, 0, 0.05); thr(tr, 1.45, -22, 0.05); thr(tr, 1.75, 16, 0.4); thr(tr, 2.05, -6, 0.75); thr(tr, 2.5, 0, 0.6);
  arms(tr, 0, P.FOLD); arms(tr, 0.9, [P.FOLD[0] + 6, P.FOLD[1] + 14, P.FOLD[2] - 10, 3]); arms(tr, 1.3, P.FOLD); arms(tr, 2.5, P.FOLD);
  body(tr, 0, [0, 0, 0], [0, 0, 0]); body(tr, 1.75, [0, -0.15, 0], [0, 0, 0]); body(tr, 2.5, [0, 0.25, 0], [0, 0, 0]);
  tips(tr, 0, 0.2); tips(tr, 2.5, 0.2); skids(tr, 0, 0); hatches(tr, 0, 0); latch(tr, 0, 0, 0); latch(tr, 2.5, 0, 0);
  if (C.extra && C.extra.startup) C.extra.startup(tr, { add, k, lin });
  T.startup = [2.5, 'hold', tr]; }
// 3 launch
{ const tr = {}; latch(tr, 0, 0, 0); latch(tr, 0.15, 0, -35); latch(tr, 0.45, -0.55, -35);
  body(tr, 0, [0, 0.25, 0], [0, 0, 0]); body(tr, 0.3, [0, -0.25, 0], [2, 0, 0]); body(tr, 0.9, [0, 1.6, 0], [3, 0, 0]);
  body(tr, 1.5, [0, 1.2, 0], [-4, 0, 0]); body(tr, 2, [0, 1.0, 0], [-8, 0, 0]);
  thr(tr, 0, 0, 0.6); thr(tr, 0.3, 0, 1.75); thr(tr, 0.9, -6, 1.45); thr(tr, 1.5, -16, 1.2); thr(tr, 2, -24, 1.25);
  skids(tr, 0, 0); skids(tr, 0.5, 0); skids(tr, 1.2, SK); skids(tr, 2, SK);
  pylons(tr, 0, 0); pylons(tr, 2, 0); arms(tr, 0, P.FOLD); arms(tr, 2, P.FOLD); hatches(tr, 0, 0); tips(tr, 0, 0.2); tips(tr, 2, 0.2);
  eye(tr, 0, [0, 0, 0], 1); eye(tr, 0.9, [8, 0, 0], 1.15); eye(tr, 2, [-4, 0, 0], 1); ant(tr, 0, 0, 0); ant(tr, 0.9, 0, 10); ant(tr, 2, 0, 6);
  if (C.extra && C.extra.launch) C.extra.launch(tr, { add, k, lin });
  T.launch = [2, 'hold', tr]; }
// 4 flight_hover
{ const tr = {}; const L = 3;
  for (const [t, y, rz, rx] of [[0, 0, 0, 0], [0.75, 0.35, 1.8, 1], [1.5, 0, 0, 0], [2.25, -0.35, -1.8, -1], [3, 0, 0, 0]]) body(tr, t, [0, y, 0], [rx, 0, rz]);
  for (const [t, j, f] of [[0, 4, 1], [0.75, -3, 1.12], [1.5, 4, 0.95], [2.25, -3, 1.1], [3, 4, 1]]) thr(tr, t, 0, f, null, j);
  arms(tr, 0, P.FOLD); arms(tr, L, P.FOLD); pylons(tr, 0, 0); skids(tr, 0, SK); hatches(tr, 0, 0); tips(tr, 0, 0.2); latch(tr, 0, -0.55, -35);
  eye(tr, 0, [0, 0, 0], 1); eye(tr, 1, [-3, 12, 0], 1.05); eye(tr, 2, [-3, -12, 0], 1); eye(tr, 3, [0, 0, 0], 1);
  ant(tr, 0, 0, 0); ant(tr, 1.5, 0, -5); ant(tr, 3, 0, 0);
  T.flight_hover = [L, 'loop', tr]; }
// 5 flight_forward
{ const tr = {}; const L = 1.5;
  for (const [t, y, rz] of [[0, 0, 0], [0.375, 0.12, 1.4], [0.75, 0, 0], [1.125, -0.12, -1.4], [1.5, 0, 0]]) body(tr, t, [0, y, 0], [-12, 0, rz]);
  for (const [t, j, f] of [[0, 3, 1.35], [0.375, -2, 1.5], [0.75, 3, 1.3], [1.125, -2, 1.48], [1.5, 3, 1.35]]) thr(tr, t, -28, f, null, j);
  arms(tr, 0, P.FOLD); arms(tr, L, P.FOLD); pylons(tr, 0, 0); skids(tr, 0, SK); hatches(tr, 0, 0); tips(tr, 0, 0.2); latch(tr, 0, -0.55, -35);
  eye(tr, 0, [8, 0, 0], 1); eye(tr, L, [8, 0, 0], 1); ant(tr, 0, 0, 16); ant(tr, 0.75, 0, 20); ant(tr, L, 0, 16);
  if (C.extra && C.extra.flight_forward) C.extra.flight_forward(tr, { add, k, lin });
  T.flight_forward = [L, 'loop', tr]; }
// 6 inspect_scan
{ const tr = {}; const L = 3; const sc = C.arms.find((a) => a.tool === 'scan') || C.arms[C.arms.length - 1];
  C.arms.forEach((a) => { if (a !== sc) { armAt(tr, a, 0, P.FOLD); armAt(tr, a, L, P.FOLD); } });
  const s = AK(sc), b = AP(sc);
  for (const [t, yaw, rx] of [[0, -22, -20], [0.75, 0, -30], [1.5, 22, -20], [2.25, 0, -30], [3, -22, -20]]) {
    add(tr, b + 'shoulder', 'rotation', [k(t, [0, yaw * s, 0])]); add(tr, b + 'upper', 'rotation', [k(t, [rx, 0, 0])]);
    add(tr, b + 'fore', 'rotation', [k(t, [10, 0, 0])]); add(tr, b + 'wrist', 'rotation', [k(t, [14, 0, 0])]); }
  for (const [t, y] of [[0, -28], [0.75, 0], [1.5, 28], [2.25, 0], [3, -28]]) eye(tr, t, [-10, y * s * -1, 0], 1.1);
  for (const [t, sc2] of [[0, 1], [0.375, 1.6], [0.75, 1], [1.125, 1.6], [1.5, 1], [1.875, 1.6], [2.25, 1], [2.625, 1.6], [3, 1]]) (C.scanTips || []).forEach((p) => add(tr, p, 'scale', [k(t, [sc2, sc2, sc2])]));
  for (const [t, y, ry] of [[0, 0, -4], [1.5, 0.2, 4], [3, 0, -4]]) body(tr, t, [0, y, 0], [2, ry, 0]);
  thr(tr, 0, 0, 1); thr(tr, 1.5, 0, 1.08, null, 3); thr(tr, 3, 0, 1); pylons(tr, 0, 0); skids(tr, 0, SK); hatches(tr, 0, 80); latch(tr, 0, -0.55, -35);
  T.inspect_scan = [L, 'loop', tr]; }
// 7 tool_deploy
{ const tr = {}; const L = 1.25;
  hatches(tr, 0, 0); hatches(tr, 0.35, 88); hatches(tr, 0.5, 80);
  arms(tr, 0, P.FOLD); arms(tr, 0.3, [P.FOLD[0] - 4, -120, 40, 0]); arms(tr, 0.7, [-34, -20, 30, 10]); arms(tr, 0.95, [P.WORK[0] - 4, P.WORK[1] + 6, P.WORK[2], P.WORK[3] + 2]); arms(tr, L, P.WORK);
  C.arms.forEach((a) => { const s = AK(a); add(tr, AP(a) + 'tool', 'rotation', [k(0, [0, 0, 0]), k(0.6, [0, 0, 0]), k(1.0, [0, 0, 180 * s]), k(L, [0, 0, 360 * s])]); });
  tips(tr, 0, 0.2); tips(tr, 0.9, 0.2); tips(tr, 1.1, 1.25); tips(tr, L, 1);
  body(tr, 0, [0, 0, 0], [0, 0, 0]); body(tr, 0.7, [0, 0.12, 0], [-2, 0, 0]); body(tr, L, [0, 0, 0], [0, 0, 0]);
  thr(tr, 0, 0, 1); thr(tr, L, 0, 1); pylons(tr, 0, 0); skids(tr, 0, SK); latch(tr, 0, -0.55, -35); eye(tr, 0, [0, 0, 0], 1); eye(tr, L, [-10, 0, 0], 1.1);
  if (C.extra && C.extra.tool_deploy) C.extra.tool_deploy(tr, { add, k, lin, step, L });
  T.tool_deploy = [L, 'hold', tr]; }
// 8 weld_repair
{ const tr = {}; const L = 2; const w = C.arms.find((a) => a.tool === 'weld') || C.arms[0];
  C.arms.forEach((a) => { if (a !== w) { armAt(tr, a, 0, [P.WORK[0] + 4, P.WORK[1], P.WORK[2] + 6, P.WORK[3] + 6]); armAt(tr, a, L, [P.WORK[0] + 4, P.WORK[1], P.WORK[2] + 6, P.WORK[3] + 6]); } });
  const s = AK(w), b = AP(w);
  for (let i = 0; i <= 8; i++) { const t = i * L / 8, a = i * Math.PI / 2;
    add(tr, b + 'upper', 'rotation', [k(t, [P.WORK[0] - 4 + Math.sin(a) * 1.5, 0, 0])]);
    add(tr, b + 'fore', 'rotation', [k(t, [P.WORK[1] + Math.cos(a) * 2, 0, 0])]);
    add(tr, b + 'wrist', 'rotation', [k(t, [P.WORK[2] + 4 + Math.sin(a) * 5, Math.cos(a) * 5 * s, 0])]);
    add(tr, b + 'shoulder', 'rotation', [k(t, [0, -(P.WORK[3] - 4) * s + Math.sin(a / 2) * 3 * s, 0])]); }
  const wt = C.weldTips || []; for (let i = 0; i <= 24; i++) { const t = i * L / 24; const v = i % 2 ? 1.5 : 0.7 + (i % 3) * 0.12; wt.forEach((p) => add(tr, p, 'scale', [lin(t, [v, v, v])])); }
  (C.tips || []).filter((p) => !wt.includes(p)).forEach((p) => add(tr, p, 'scale', [k(0, [1, 1, 1])]));
  for (const [t, y, rx] of [[0, 0, 3], [0.5, -0.06, 3.6], [1, 0, 3], [1.5, 0.06, 2.4], [2, 0, 3]]) body(tr, t, [0, y, 0], [rx, 0, 0]);
  for (const [t, f] of [[0, 1], [0.5, 1.06], [1, 0.97], [1.5, 1.05], [2, 1]]) thr(tr, t, 3, f, null, 2);
  eye(tr, 0, [-14, 6 * s * -1, 0], 0.85); eye(tr, 1, [-15, 5 * s * -1, 0], 0.8); eye(tr, 2, [-14, 6 * s * -1, 0], 0.85);
  pylons(tr, 0, 0); skids(tr, 0, SK); hatches(tr, 0, 80); latch(tr, 0, -0.55, -35);
  if (C.extra && C.extra.weld_repair) C.extra.weld_repair(tr, { add, k, lin, step, L });
  T.weld_repair = [L, 'loop', tr]; }
// 9 component_repair
{ const tr = {}; const L = 3;
  C.arms.forEach((a, i) => { const s = AK(a), b = AP(a);
    const seq = (a.lead || (!C.arms.some((x) => x.lead) && i === 0)) ? [[0, -30, 10, 22], [0.75, -18, -10, 34], [1.5, -32, 16, 20], [2.25, -20, -6, 30], [3, -30, 10, 22]]
      : [[0, -26, 18, 16], [0.75, -27, 18, 14], [1.5, -24, 12, 20], [2.25, -27, 18, 14], [3, -26, 18, 16]];
    seq.forEach(([t, u, f, wr]) => { add(tr, b + 'upper', 'rotation', [k(t, [u, 0, 0])]); add(tr, b + 'fore', 'rotation', [k(t, [f, 0, 0])]);
      add(tr, b + 'wrist', 'rotation', [k(t, [wr, 0, a.twist ? (t % 1.5 === 0 ? 0 : 90 * s) : 0])]);
      add(tr, b + 'shoulder', 'rotation', [k(t, [0, -(i === 0 ? 10 : 4) * s, 0])]); }); });
  (C.tips || []).forEach((p) => add(tr, p, 'scale', [k(0, [1, 1, 1]), k(0.75, [1.3, 1.3, 1.3]), k(1.5, [1, 1, 1]), k(2.25, [1.3, 1.3, 1.3]), k(3, [1, 1, 1])]));
  for (const [t, y, rx] of [[0, 0, 2], [0.75, -0.1, 4], [1.5, 0, 2], [2.25, -0.1, 4], [3, 0, 2]]) body(tr, t, [0, y, 0], [rx, 0, 0]);
  thr(tr, 0, 2, 1); thr(tr, 1.5, 4, 1.06, null, 2); thr(tr, 3, 2, 1);
  eye(tr, 0, [-12, 0, 0], 1); eye(tr, 1.5, [-12, 6, 0], 1); eye(tr, 3, [-12, 0, 0], 1);
  pylons(tr, 0, 0); skids(tr, 0, SK); hatches(tr, 0, 80); latch(tr, 0, -0.55, -35);
  if (C.extra && C.extra.component_repair) C.extra.component_repair(tr, { add, k, lin, step, L });
  T.component_repair = [L, 'loop', tr]; }
// 10 tool_retract
{ const tr = {}; const L = 1.0;
  tips(tr, 0, 1); tips(tr, 0.2, 0.2);
  arms(tr, 0, P.WORK); arms(tr, 0.35, [-34, -20, 30, 10]); arms(tr, 0.7, [P.FOLD[0] - 4, -120, 40, 0]); arms(tr, 0.85, [P.FOLD[0], P.FOLD[1] - 4, P.FOLD[2], 0]); arms(tr, L, P.FOLD);
  hatches(tr, 0, 80); hatches(tr, 0.7, 80); hatches(tr, 0.95, -4); hatches(tr, L, 0);
  body(tr, 0, [0, 0, 0], [0, 0, 0]); body(tr, 0.95, [0, -0.1, 0], [0, 0, 0]); body(tr, L, [0, 0, 0], [0, 0, 0]);
  thr(tr, 0, 0, 1); thr(tr, L, 0, 1); pylons(tr, 0, 0); skids(tr, 0, SK); latch(tr, 0, -0.55, -35); eye(tr, 0, [-10, 0, 0], 1.1); eye(tr, L, [0, 0, 0], 1);
  if (C.extra && C.extra.tool_retract) C.extra.tool_retract(tr, { add, k, lin, step, L });
  T.tool_retract = [L, 'hold', tr]; }
// 11 dock_approach
{ const tr = {}; const L = 2.5;
  body(tr, 0, [0, 1.0, 0], [-8, 0, 0]); body(tr, 0.8, [0, 1.1, 0], [7, 0, 0]); body(tr, 1.6, [0, 0.6, 0], [1, 0, 0]); body(tr, L, [0, 0.15, 0], [0, 0, 0]);
  thr(tr, 0, -24, 1.25); thr(tr, 0.8, 22, 1.35); thr(tr, 1.6, 4, 0.95); thr(tr, 2.1, -3, 0.85, null, 2); thr(tr, L, 0, 0.75);
  skids(tr, 0, SK); skids(tr, 1.0, SK); skids(tr, 1.9, -4); skids(tr, L, 0);
  arms(tr, 0, P.FOLD); arms(tr, L, P.FOLD); pylons(tr, 0, 0); pylons(tr, L, 0); hatches(tr, 0, 0); tips(tr, 0, 0.2); latch(tr, 0, -0.55, -35); latch(tr, L, -0.55, -35);
  eye(tr, 0, [-4, 0, 0], 1); eye(tr, 1.2, [-18, 0, 0], 1.2); eye(tr, L, [-10, 0, 0], 1); ant(tr, 0, 0, 6); ant(tr, L, 0, 0);
  T.dock_approach = [L, 'hold', tr]; }
// 12 dock_clamp
{ const tr = {}; const L = 1.5;
  latch(tr, 0, -0.55, -35); latch(tr, 0.3, 0.6, -35); latch(tr, 0.5, 0.6, 0); latch(tr, 0.75, 0, 0); latch(tr, L, 0, 0);
  body(tr, 0, [0, 0.15, 0], [0, 0, 0]); body(tr, 0.55, [0, 0.15, 0], [0, 0, 0]); body(tr, 0.75, [0, -0.22, 0], [1.5, 0, 0]);
  body(tr, 0.95, [0, 0.05, 0], [-0.6, 0, 0]); body(tr, 1.15, [0, 0, 0], [0, 0, 0]); body(tr, L, [0, 0, 0], [0, 0, 0]);
  thr(tr, 0, 0, 0.75); thr(tr, 0.7, 0, 0.5); thr(tr, 0.95, 0, 0.05); thr(tr, L, 0, 0.05);
  pylons(tr, 0, 0); pylons(tr, 0.9, 0); pylons(tr, 1.35, PY + 3); pylons(tr, L, PY);
  skids(tr, 0, 0); arms(tr, 0, P.FOLD); arms(tr, L, P.FOLD); hatches(tr, 0, 0); tips(tr, 0, 0.2);
  eye(tr, 0, [-10, 0, 0], 1); eye(tr, 1.0, [0, 0, 0], 0.9); eye(tr, L, [0, 0, 0], 0.8); ant(tr, 0, 0, 0); ant(tr, 1.1, 0, 0); ant(tr, L, -0.7, 0);
  if (C.extra && C.extra.dock_clamp) C.extra.dock_clamp(tr, { add, k, lin, step, L });
  T.dock_clamp = [L, 'hold', tr]; }
// 13 emergency_recall
{ const tr = {}; const L = 1.0;
  for (let i = 0; i <= 8; i++) { const t = i * L / 8, sh = (i % 2 ? 1 : -1);
    body(tr, t, [sh * 0.08, 0.1 * sh, 0], [-16 + sh * 1.2, sh * 1.5, sh * 2.2]);
    thr(tr, t, -32 + sh * 3, i % 2 ? 1.95 : 1.65, null, 2);
    eye(tr, t, [6, 0, 0], i % 2 ? 1.35 : 0.75);
    ant(tr, t, 0, 22 + sh * 6); }
  arms(tr, 0, P.FOLD); arms(tr, L, P.FOLD); pylons(tr, 0, 0); skids(tr, 0, SK); hatches(tr, 0, 0); tips(tr, 0, 0.2); latch(tr, 0, -0.55, -35);
  if (C.extra && C.extra.emergency_recall) C.extra.emergency_recall(tr, { add, k, lin, step, L });
  T.emergency_recall = [L, 'loop', tr]; }
// 14 damaged_limp
{ const tr = {}; const L = 2.5; const bad = C.thrusters[0];
  for (const [t, y, rz, ry] of [[0, -0.2, 11, 0], [0.4, -0.55, 14, -3], [0.7, -0.3, 10, -1], [1.3, -0.65, 15, 3], [1.7, -0.25, 9, 1], [2.1, -0.5, 13, -2], [2.5, -0.2, 11, 0]]) body(tr, t, [0, y, 0], [-3, ry, rz]);
  C.thrusters.forEach((th, i) => { if (th === bad) { for (const [t, rx, f] of [[0, 18, 0.9], [0.3, 22, 0.15], [0.45, 16, 1.1], [0.9, 20, 0.1], [1.0, 24, 0.85], [1.6, 18, 0.2], [1.75, 21, 1.0], [2.5, 18, 0.9]]) {
      add(tr, th.bone, 'rotation', [k(t, [rx, 0, 0])]); add(tr, th.flame, 'scale', [lin(t, [1, f, 1])]); } }
    else { add(tr, th.bone, 'rotation', [k(0, [-6, 0, 0]), k(1.25, [-10, 0, 0]), k(L, [-6, 0, 0])]); add(tr, th.flame, 'scale', [k(0, [1, 1.3, 1]), k(1.25, [1, 1.45, 1]), k(L, [1, 1.3, 1])]); } });
  if (C.rear) add(tr, C.rear.flame, 'scale', [k(0, [1, 1, 0.6]), k(1.2, [1, 1, 0.2]), k(L, [1, 1, 0.6])]);
  const limp = C.arms.find((a) => a.limp) || C.arms[C.arms.length - 1], ls = AK(limp), lb = AP(limp);
  C.arms.forEach((a) => { if (a !== limp) { armAt(tr, a, 0, P.FOLD); armAt(tr, a, L, P.FOLD); } });
  for (const [t, u, f] of [[0, -62, -18], [0.6, -54, -30], [1.25, -66, -10], [1.9, -56, -28], [2.5, -62, -18]]) {
    add(tr, lb + 'upper', 'rotation', [k(t, [u, 0, 0])]); add(tr, lb + 'fore', 'rotation', [k(t, [f, 0, 0])]);
    add(tr, lb + 'wrist', 'rotation', [k(t, [-20, 0, 10 * ls])]); add(tr, lb + 'shoulder', 'rotation', [k(t, [0, 12 * ls, 0])]); }
  for (const [t, s2] of [[0, 1], [0.2, 0.3], [0.3, 1], [1.1, 0.95], [1.2, 0.2], [1.35, 0.9], [2.5, 1]]) eye(tr, t, [-6, 0, 0], s2, 'linear');
  pylons(tr, 0, 0); skids(tr, 0, SK * 0.6); hatches(tr, 0, 0); tips(tr, 0, 0.2); latch(tr, 0, -0.55, -35); ant(tr, 0, 0, -12); ant(tr, 1.3, 0, -18); ant(tr, L, 0, -12);
  if (C.extra && C.extra.damaged_limp) C.extra.damaged_limp(tr, { add, k, lin, step, L });
  T.damaged_limp = [L, 'loop', tr]; }
// 15 shutdown
{ const tr = {}; const L = 2.0;
  thr(tr, 0, 0, 0.9); thr(tr, 0.5, 0, 0.4); thr(tr, 0.7, 0, 0.7); thr(tr, 1.0, 0, 0.05); thr(tr, L, 0, 0.05);
  eye(tr, 0, [0, 0, 0], 1); eye(tr, 0.6, [0, 0, 0], 0.5); eye(tr, 0.75, [0, 0, 0], 0.9); eye(tr, 1.4, [-14, 0, 0], 0.15); eye(tr, L, [-16, 0, 0], 0.05);
  body(tr, 0, [0, 0.2, 0], [0, 0, 0]); body(tr, 1.0, [0, 0.05, 0], [0, 0, 0]); body(tr, 1.3, [0, -0.7, 0], [-3, 0, 1.5]); body(tr, 1.55, [0, -0.45, 0], [-2, 0, 0.8]); body(tr, L, [0, -0.55, 0], [-2.5, 0, 1]);
  arms(tr, 0, P.FOLD); arms(tr, 1.2, P.FOLD); arms(tr, 1.5, [P.FOLD[0] - 10, P.FOLD[1] + 8, P.FOLD[2] - 12, 0]); arms(tr, L, [P.FOLD[0] - 8, P.FOLD[1] + 6, P.FOLD[2] - 10, 0]);
  pylons(tr, 0, 0); pylons(tr, 1.0, 0); pylons(tr, 1.6, PY); pylons(tr, L, PY); skids(tr, 0, 0); hatches(tr, 0, 0); tips(tr, 0, 0.2); latch(tr, 0, 0, 0);
  ant(tr, 0, 0, 0); ant(tr, 1.2, 0, 0); ant(tr, L, -0.7, 0);
  if (C.extra && C.extra.shutdown) C.extra.shutdown(tr, { add, k, lin, step, L });
  T.shutdown = [L, 'hold', tr]; }

for (const n of ['docked_idle', 'flight_hover', 'inspect_scan', 'dock_approach']) if (C.extra && C.extra[n]) C.extra[n](T[n][2], { add, k, lin, step, L: T[n][0] });
// Loops: a bone that only holds a pose still gets servo micro-motion (>= 5 loop-closed keys) so nothing in a
// cycle is frozen or a two-key back-and-forth. Amplitudes are deliberately tiny (<= 0.8 deg, 0.03 u, 4 % scale).
function densify(len, tr) {
  let seed = 1;
  for (const bone in tr) for (const ch in tr[bone]) {
    const keys = tr[bone][ch]; if (keys.length >= 4) continue;
    const at = (t) => { // evaluate the sparse track (step-free, linear) at t
      const ks = keys.slice().sort((a, b) => a[0] - b[0]);
      if (t <= ks[0][0]) return ks[0][1]; if (t >= ks[ks.length - 1][0]) return ks[ks.length - 1][1];
      for (let i = 1; i < ks.length; i++) if (t <= ks[i][0]) { const a = ks[i - 1], b = ks[i], u = (t - a[0]) / (b[0] - a[0] || 1); return a[1].map((v, j) => v + (b[1][j] - v) * u); }
    };
    const ph = (seed++ * 1.7) % 6.283, amp = ch === 'rotation' ? (bone.includes('arm') ? 0.8 : 0.45) : ch === 'position' ? 0.03 : 0.04;
    const out = [];
    for (let i = 0; i <= 4; i++) { const t = len * i / 4, base = at(i === 4 ? 0 : t), w = Math.sin(ph + (i % 4) * Math.PI / 2);
      const v = ch === 'scale' ? base.map((x) => x * (1 + amp * w)) : base.map((x, j) => x + amp * w * (j === 0 ? 1 : j === 1 ? 0.6 : 0.3));
      out.push([t, v.map((x) => Math.round(x * 1000) / 1000), 'catmullrom']); }
    tr[bone][ch] = out;
  }
}
for (const n of C.states) if (T[n][1] === 'loop') densify(T[n][0], T[n][2]);
const names = [];
for (const n of C.states) { const [len, loop, tr] = T[n]; VD.anim(A(n), len, loop, tr); names.push(A(n)); }
VD.restPose();
return { animations: names.length, names };
