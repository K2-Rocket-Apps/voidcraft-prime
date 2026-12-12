// Mechanism travel report: for every animation, the largest world-space displacement of each bone origin
// (model units) and the largest rotation / scale change, sampled at 24 points. params.prefix filters animations.
const res = {};
VD.defaultPose(); Canvas.updateAll();
const bind = {}; Group.all.forEach((g) => { g.mesh.updateMatrixWorld(true); bind[g.name] = g.mesh.getWorldPosition(new THREE.Vector3()); });
for (const a of Animation.all) {
  const L = a.length, mv = {}, sc = {};
  for (let i = 0; i <= 24; i++) {
    VD.pose(a.name, L * i / 24);
    Group.all.forEach((g) => { g.mesh.updateMatrixWorld(true); const p = g.mesh.getWorldPosition(new THREE.Vector3());
      mv[g.name] = Math.max(mv[g.name] || 0, p.distanceTo(bind[g.name]));
      const s = g.mesh.scale; sc[g.name] = Math.max(sc[g.name] || 0, Math.abs(s.x - 1), Math.abs(s.y - 1), Math.abs(s.z - 1)); });
  }
  const top = Object.entries(mv).filter(([, v]) => v > 0.5).sort((x, y) => y[1] - x[1]);
  res[a.name.split('.').pop()] = { len: L, loop: a.loop, moving_bones: top.length, max_travel: top.length ? +top[0][1].toFixed(1) : 0,
    top: top.slice(0, 4).map(([n, v]) => n + ':' + v.toFixed(1)), lights_changing: Object.values(sc).filter((v) => v > 0.05).length };
}
VD.restPose();
return res;
