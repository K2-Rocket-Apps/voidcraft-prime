// params: poses [[label, animName|null, t]]; returns world-space AABB (model units and blocks) of every cube
const out = {};
for (const [label, an, t] of params.poses) {
  if (an) VD.pose(an, t); else VD.defaultPose();
  const box = new THREE.Box3(), tmp = new THREE.Box3();
  Cube.all.forEach((c) => { if (!c.mesh || c.visibility === false) return; c.mesh.updateMatrixWorld(true); tmp.setFromObject(c.mesh); box.union(tmp); });
  const sz = [box.max.x - box.min.x, box.max.y - box.min.y, box.max.z - box.min.z];
  out[label] = { min: [box.min.x, box.min.y, box.min.z].map((v) => +v.toFixed(2)), max: [box.max.x, box.max.y, box.max.z].map((v) => +v.toFixed(2)),
    units: sz.map((v) => +v.toFixed(2)), blocks: sz.map((v) => +(v / 16).toFixed(3)) };
}
VD.restPose();
return out;
