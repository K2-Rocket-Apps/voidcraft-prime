await new Promise((r) => setTimeout(r, 1000));
// params: dir, prefix, d (distance), ty (target y), poses: [[name, anim|null, t]]
VD.hideHelpers();
const d = params.d || 30, ty = params.ty || 8, out = [];
const views = params.views || {
  front: [[0, ty + 2, -d], [0, ty, -1]],
  side: [[d, ty + 2, 0], [0, ty, 0]],
  three_quarter: [[d * 0.7, ty + d * 0.32, -d * 0.7], [0, ty, -1]],
  rear_three_quarter: [[-d * 0.7, ty + d * 0.3, d * 0.7], [0, ty, 0]],
};
for (const [label, an, t] of params.poses || [['', null, 0]]) {
  if (an) VD.pose(an, t); else VD.defaultPose();
  VD.hideHelpers();
  for (const v in views) { if (params.only && !params.only.includes(v)) continue;
    VD.cam(views[v][0], views[v][1], 40); out.push(VD.shot(params.dir + '/' + params.prefix + (label ? label + '_' : '') + v + '.png')); }
}
VD.restPose();
return out;
