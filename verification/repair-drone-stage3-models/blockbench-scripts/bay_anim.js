// Shared GeckoLib animation generator for the drone bay block entities.
// Every animation is a timeline over a small mechanical state (0..1 per actuator) that starts where the previous
// gameplay step left it; the bay's pose(state, t) maps state to bone channels. Sampled at 12 fps, constant runs
// are collapsed. Lights are scale channels (0 = dark lamp) and spins are linear.
const C = VD.BAY, A = (n) => 'animation.' + C.id + '.' + n, FPS = 12;
const ease = (x) => (x <= 0 ? 0 : x >= 1 ? 1 : x * x * (3 - 2 * x));
const out = [];
for (const name of C.order) {
  const an = C.anims[name], L = an.len, loop = an.loop ? 'loop' : 'hold';
  const start = Object.assign({}, C.closed, an.start || {});
  const N = Math.round(L * FPS), tracks = {};
  for (let i = 0; i <= N; i++) {
    const t = i === N ? L : i / FPS, s = Object.assign({}, start);
    for (const [key, to, t0, t1] of an.segs || []) { const from = s[key]; s[key] = from + (to - from) * ease((t - t0) / (t1 - t0)); }
    Object.assign(s, an.lights ? an.lights(t, L, s) : {});
    const p = C.pose(s, t, L);
    for (const bone in p) for (const ch in p[bone]) {
      const k = bone + '|' + ch; (tracks[k] = tracks[k] || []).push([t, p[bone][ch].map((v) => Math.round(v * 1000) / 1000)]);
    }
  }
  const tr = {};
  for (const k in tracks) {
    const [bone, ch] = k.split('|'), ks = tracks[k], same = (a, b) => a[1].every((v, j) => Math.abs(v - b[1][j]) < 1e-3);
    // Position samples already follow the eased actuator stroke. A cubic overshoot crosses the wing step.
    const lin = ch === 'position' || ch === 'scale' || (C.linear || []).some((p) => bone.startsWith(p));
    let keep = ks.filter((key, i) => i === 0 || i === ks.length - 1 || !(same(key, ks[i - 1]) && same(key, ks[i + 1])));
    if (keep.every((key) => same(key, keep[0]))) keep = an.loop ? [0, 1, 2, 3, 4].map((j) => [L * j / 4, keep[0][1]]) : [[0, keep[0][1]]];
    tr[bone] = tr[bone] || {}; tr[bone][ch] = keep.map(([t, v]) => [t, v, lin ? 'linear' : 'catmullrom']);
  }
  VD.anim(A(name), L, loop, tr); out.push(A(name));
}
// Fit is independent of the actuator timeline. Its position channels leave the clamp hinge rotations alone.
const heavy = C.id.endsWith('bastion');
const sockets = {light: [3.39, -1.65, 2.65], standard: [4.55, -1.4, 4.4], capital: [10.54, -0.95, 11.85]};
const base = heavy ? [10.65, -0.95, 11.85] : sockets.standard;
for (const [grade, [edge, fore, aft]] of Object.entries(sockets)) {
  const tr = {};
  for (const [end,z] of [['fore',fore - base[1]],['aft',aft - base[2]]]) for (const side of ['right','left']) {
    // Author in Blockbench model axes. The exporter converts X for the Bedrock skeleton.
    tr['clamp_' + end + '_' + side] = {position:[[0,[(side === 'right' ? 1 : -1) * (edge - base[0]),heavy && grade !== 'capital' ? -0.22 : 0,z],'linear']]};
  }
  VD.anim(A('fit_' + grade), 1, 'loop', tr);
}
VD.restPose();
return { animations: out.length, names: out };
