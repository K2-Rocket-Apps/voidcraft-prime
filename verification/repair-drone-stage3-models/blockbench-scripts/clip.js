// params: dir, seq [[anim, t0, t1]...], fps, pos, tgt, orbit (rad/sec)
await new Promise((r) => setTimeout(r, 500));
VD.hideHelpers();
const seq = params.seq.map(([n, a, b]) => ['animation.' + params.id + '.' + n, a, b]);
const res = VD.frames(seq, params.fps || 24, params.dir, params.pos, params.tgt, 0, params.orbit || 0);
VD.restPose();
return res;
