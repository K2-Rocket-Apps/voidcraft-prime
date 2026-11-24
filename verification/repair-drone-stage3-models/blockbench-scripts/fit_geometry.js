// Run on the Stage 3 model in Blockbench, ahead of animation export. All measurements are in model units.
const id = params.id, kind = id.split('_').pop();
const round = x => Math.round(x * 1000) / 1000;
const transform = (node, axis, fn) => {
  for (const v of ['origin', 'from', 'to']) if (node[v]) node[v][axis] = round(fn(node[v][axis]));
};
if (id.startsWith('repair_drone_')) {
  const extension = {light: 0.85, standard: 1.2, capital: 2.45}[kind];
  // The stowed tool tips sit lower than the original landing rails. Extend only the landing gear.
  for (const c of Cube.all.filter(c => c.name.startsWith('skid_'))) {
    if (c.name.includes('_strut_')) {
      c.from[1] = round(c.from[1] - extension);
      c.origin[1] = round(c.origin[1] - extension / 2);
    } else if (/skid_(rail|pad|hydraulic)/.test(c.name)) {
      transform(c, 1, y => y - extension);
    }
  }
} else {
  const heavy = kind === 'bastion', acrossZ = kind === 'endeavour';
  const roof = heavy ? 176 : 80, half = heavy ? 32 : 24;
  const socket = heavy ? { fore: -0.95, aft: 11.85, edge: 10.65 } : { fore: -1.4, aft: 4.4, edge: 4.55 };
  const inner = {endeavour: 10, strake: 6.3, bastion: 9.8}[kind];
  const ref = Group.all.find(g => g.name === 'clamp_fore_right');
  const floor = ref.origin[1];
  for (const group of Group.all.filter(g => /^clamp_(fore|aft)_(left|right)$/.test(g.name))) {
    const [, end, side] = group.name.split('_'), sign = side === 'right' ? 1 : -1;
    const dx = sign * (socket.edge - inner), dz = socket[end] - group.origin[2];
    for (const n of [group, ...group.children]) {
      transform(n, 0, x => x + dx); transform(n, 2, z => z + dz);
      // The gripping lip reaches the skid rail just above the sole. The base remains on the platform.
      transform(n, 1, y => floor + (y - floor) * (heavy ? 0.32 : kind === 'strake' ? 0.43 : 0.34));
    }
  }
  const door = node => {
    for (let n = node; n && n !== 'root'; n = n.parent)
      if (/^(outer_)?door_(north|south|inboard|outboard|east|west)/.test(n.name)) return true;
    return false;
  };
  for (const n of [...Group.all,...Cube.all]) {
    if (n.name.startsWith('beacon_')) {
      const step = kind === 'strake' && n.origin[0] < 0 ? 16 : 0;
      transform(n, 1, y => y + 0.15 + step);
    }
    if (kind === 'strake' && n.name.startsWith('guide_light_') && n.origin[0] < -half)
      transform(n, 1, y => y + 16);
    if (door(n) || n.name === 'outer_door_seal' || n.name === 'outer_door_seal_strip')
      transform(n, 1, y => roof + (y - roof) * 0.31);
    if (heavy && n.name.startsWith('iris_petal_')) transform(n, 1, y => 80 + (y - 80) * 0.26);
    if (heavy && n.name.startsWith('iris_seal')) transform(n, 1, y => 80 + (y - 80) * 0.26);
  }
  if (heavy) {
    // Four continuous corner rails would cross the iris in its closed and moving poses.
    // The upper and lower guide shoes straddle the short break around the gate.
    for (const lower of Cube.all.filter(c => /^rail_[ew][ns]$/.test(c.name))) {
      const upper = new Cube(lower.getSaveCopy()); upper.name = lower.name + '_upper';
      upper.from[1] = 89; lower.to[1] = 73; upper.init().addTo(lower.parent);
      if (VD.order.includes(lower)) { VD.order.push(upper); VD.mat[upper.uuid] = {m:'metal'}; }
    }
    for (const shoe of Cube.all.filter(c => c.name.startsWith('lift_carriage_'))) {
      shoe.to[1] = 39;
    }
  }
  if (acrossZ) {
    // The 43.9-unit folded Capital must pass through the coaming, including the off-centre nose.
    for (const c of Cube.all.filter(c => /^coaming_(hazard_)?(north|south)$/.test(c.name))) {
      const sign = Math.sign(c.origin[2]);
      transform(c, 2, z => sign * (24 - (24 - sign * z) * 0.35));
    }
  }
  // Keep every approach lamp clear of a sliding leaf. The lamps nearest each mouth sit beyond its guide.
  for (const n of [...Group.all,...Cube.all].filter(n => n.name.startsWith('guide_light_'))) {
    const ax = acrossZ ? 2 : 0;
    if (n.origin[1] >= roof && Math.abs(n.origin[ax]) > half && Math.abs(n.origin[3 - ax]) < half) {
      transform(n, ax, v => v + Math.sign(n.origin[ax]) * (half + 1));
    }
  }
  // Guide rails bear on the neighbouring roof cells. Reuse the runner face material in the edited project.
  const runner = Cube.all.find(c => /door_.*_runner/.test(c.name));
  const frame = Group.all.find(g => g.name === 'bay_frame');
  for (const side of [-1,1]) for (const end of [-1,1]) {
    if (kind === 'strake' && end < 0) continue; // Both shutters stack outboard of the wing-root step.
    const cross = side * (half - 1.4), along = end * (1.5 * half + 0.4);
    const pos = acrossZ ? [cross,roof + 0.5,along] : [along,roof + 0.5,cross];
    const size = acrossZ ? [1.6,1,half] : [half,1,1.6];
    const rail = new Cube({name:'roof_guide_' + (side < 0 ? 'left_' : 'right_') + (end < 0 ? 'fore' : 'aft'),
      box_uv:false,autouv:0,from:pos.map((x,i)=>x - size[i]/2),to:pos.map((x,i)=>x + size[i]/2),origin:pos});
    rail.init().addTo(frame);
    for (const f in rail.faces) rail.faces[f].extend(runner.faces[f]);
    if (VD.order.includes(runner)) { VD.order.push(rail); VD.mat[rail.uuid] = {m:'metal'}; }
  }
}
Canvas.updateAll();
return true;
