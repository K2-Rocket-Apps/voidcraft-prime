// Voidcraft repair drone builder helpers, evaluated inside Blockbench via MCP execute_script.
const VD = window.VD = window.VD || {};
VD.reset = function () { VD.mat = {}; VD.groups = {}; VD.order = []; };
if (!VD.mat) VD.reset();
const r3 = (v) => v.map((n) => Math.round(n * 1000) / 1000);
VD.group = function (name, origin, parent, rotation) {
  const g = new Group({ name, origin: r3(origin), rotation: rotation || [0, 0, 0] });
  g.init();
  if (parent) g.addTo(VD.groups[parent]);
  VD.groups[name] = g;
  return g;
};
// mirrored bone pair: name uses {s} for side, origin given for the RIGHT (+x) side
VD.mgroup = function (tmpl, origin, parentTmpl, rotation) {
  const rot = rotation || [0, 0, 0];
  for (const s of ['right', 'left']) {
    const k = s === 'right' ? 1 : -1;
    VD.group(tmpl.replace('{s}', s), [origin[0] * k, origin[1], origin[2]],
      parentTmpl ? parentTmpl.replace('{s}', s) : null, [rot[0], rot[1] * k, rot[2] * k]);
  }
};
VD.cube = function (name, bone, from, to, mat, o) {
  o = o || {};
  const f = [Math.min(from[0], to[0]), Math.min(from[1], to[1]), Math.min(from[2], to[2])];
  const t = [Math.max(from[0], to[0]), Math.max(from[1], to[1]), Math.max(from[2], to[2])];
  const origin = o.origin || [(f[0] + t[0]) / 2, (f[1] + t[1]) / 2, (f[2] + t[2]) / 2];
  const c = new Cube({ name, from: r3(f), to: r3(t), origin: r3(origin), rotation: o.rot || [0, 0, 0],
    inflate: o.inflate || 0, box_uv: false, autouv: 0 });
  c.init();
  const g = VD.groups[bone];
  if (!g) throw new Error('no bone ' + bone + ' for ' + name);
  c.addTo(g);
  VD.mat[c.uuid] = { m: mat, deco: o.deco || null };
  VD.order.push(c);
  return c;
};
VD.box = function (name, bone, center, size, mat, o) {
  const f = center.map((v, i) => v - size[i] / 2), t = center.map((v, i) => v + size[i] / 2);
  return VD.cube(name, bone, f, t, mat, o);
};
// mirrored box: name/bone may contain {s}; center given for the right side (+x)
VD.mbox = function (name, bone, center, size, mat, o) {
  o = o || {};
  for (const s of ['right', 'left']) {
    const k = s === 'right' ? 1 : -1;
    const oo = Object.assign({}, o);
    if (o.rot) oo.rot = [o.rot[0], o.rot[1] * k, o.rot[2] * k];
    if (o.origin) oo.origin = [o.origin[0] * k, o.origin[1], o.origin[2]];
    const n = name.includes('{s}') ? name.replace('{s}', s) : name + '_' + s;
    VD.box(n, bone.replace('{s}', s), [center[0] * k, center[1], center[2]], size, mat, oo);
  }
};
// octagonal prism (4 cubes) along axis 'x'|'y'|'z'; r = flat-to-flat half width
VD.oct = function (name, bone, center, r, len, axis, mat, o) {
  o = o || {};
  const F = 2 * r, s = F * 0.4142;
  const sz = (a, b, l) => axis === 'x' ? [l, a, b] : axis === 'y' ? [a, l, b] : [a, b, l];
  const rr = (d) => axis === 'x' ? [d, 0, 0] : axis === 'y' ? [0, d, 0] : [0, 0, d];
  const dl = o.dl || 0.02, parts = [[F, s, len, 0], [s, F, len - dl, 0], [F, s, len - 2 * dl, 45], [s, F, len - 3 * dl, 45]];
  if (o.simple) parts.splice(2, 2);
  return parts.map((p, i) => VD.box(name + (i ? '_' + i : ''), bone, center, sz(p[0], p[1], p[2]), mat,
    Object.assign({}, o, { rot: p[3] ? rr(p[3]) : (o.rot || [0, 0, 0]), origin: center })));
};
VD.moct = function (name, bone, center, r, len, axis, mat, o) {
  for (const s of ['right', 'left']) {
    const k = s === 'right' ? 1 : -1;
    const n = name.includes('{s}') ? name.replace('{s}', s) : name + '_' + s;
    VD.oct(n, bone.replace('{s}', s), [center[0] * k, center[1], center[2]], r, len, axis, mat, o);
  }
};

// ---------------------------------------------------------------- texture
VD.rng = function (seed) { let x = seed >>> 0 || 1; return () => ((x = (x * 1664525 + 1013904223) >>> 0) / 4294967296); };
VD.hex = function (h) { const n = parseInt(h.slice(1), 16); return [(n >> 16) & 255, (n >> 8) & 255, n & 255]; };
VD.shade = function (h, k) {
  const c = VD.hex(h).map((v) => Math.max(0, Math.min(255, Math.round(k >= 0 ? v + (255 - v) * k : v * (1 + k)))));
  return 'rgb(' + c.join(',') + ')';
};
VD.faceSize = function (c, f) {
  const d = [c.to[0] - c.from[0], c.to[1] - c.from[1], c.to[2] - c.from[2]];
  if (f === 'north' || f === 'south') return [d[0], d[1]];
  if (f === 'east' || f === 'west') return [d[2], d[1]];
  return [d[0], d[2]];
};
VD.texture = function (opts) {
  const R = opts.density || 4, P = 0.25;
  const q = (v) => Math.max(0.5, Math.ceil(v / P) * P);
  const items = [];
  for (const c of VD.order) for (const f of ['north', 'east', 'south', 'west', 'up', 'down']) {
    const s = VD.faceSize(c, f); items.push({ c, f, w: q(s[0]), h: q(s[1]) });
  }
  items.sort((a, b) => b.h - a.h || b.w - a.w);
  let W = 0;
  for (const cand of opts.sizes || [128, 256]) {
    let x = 0, y = 0, rowH = 0, ok = true;
    for (const it of items) {
      if (x + it.w > cand) { x = 0; y += rowH + P; rowH = 0; }
      it.x = x; it.y = y; x += it.w + P; rowH = Math.max(rowH, it.h);
      if (y + it.h > cand) { ok = false; break; }
    }
    if (ok) { W = cand; break; }
  }
  if (!W) throw new Error('atlas overflow');
  Project.texture_width = W; Project.texture_height = W;
  const px = W * R;
  const cv = document.createElement('canvas'); cv.width = px; cv.height = px;
  const g = cv.getContext('2d');
  const gv = document.createElement('canvas'); gv.width = px; gv.height = px;
  const gg = gv.getContext('2d');
  g.imageSmoothingEnabled = false;
  const M = opts.materials;
  let seed = 7;
  for (const it of items) {
    const info = VD.mat[it.c.uuid];
    const mat = M[info.m] || M.hull;
    const X = Math.round(it.x * R), Y = Math.round(it.y * R), Wp = Math.round(it.w * R), Hp = Math.round(it.h * R);
    VD.paint(g, gg, mat, X, Y, Wp, Hp, it.f, info, VD.rng(seed++ * 7919), R, opts);
    it.c.faces[it.f].uv = [it.x, it.y, it.x + it.w, it.y + it.h];
  }
  const url = cv.toDataURL('image/png');
  Texture.all.slice().forEach((t) => t.remove(true));
  const tex = new Texture({ name: opts.name + '.png', width: px, height: px }).fromDataURL(url).add(false);
  tex.uv_width = W; tex.uv_height = W;
  for (const c of VD.order) for (const f in c.faces) c.faces[f].texture = tex.uuid;
  VD.glowURL = gv.toDataURL('image/png');
  VD.texURL = url;
  Canvas.updateAll();
  return { atlas: W, px, faces: items.length };
};
// The skin is hull plate. Exposed leaf edges instead show the steel web, guide strip and compression seal.
VD.paintDoorEdge = function (g, x, y, w, h, density, random) {
  g.save();
  g.beginPath(); g.rect(x, y, w, h); g.clip();
  g.translate(x, y);
  const band = (top, height, color) => {
    g.fillStyle = color; g.fillRect(0, Math.round(top * h), w, Math.max(1, Math.round(height * h)));
  };
  const steel = g.createLinearGradient(0, 0, 0, h);
  steel.addColorStop(0, '#81888d'); steel.addColorStop(0.38, '#586268'); steel.addColorStop(1, '#313940');
  g.fillStyle = steel; g.fillRect(0, 0, w, h);
  band(0, 0.09, '#939b9d'); band(0.1, 0.055, '#363f44'); band(0.24, 0.1, '#1d2528');
  band(0.34, 0.035, '#77858a'); band(0.76, 0.13, '#23282c'); band(0.9, 0.1, '#606b72');
  const spacing = Math.max(12, density * 8), r = Math.max(1, Math.round(density * 0.4));
  for (let at = spacing / 2; at < w; at += spacing) {
    const cx = Math.round(at), cy = Math.round(h * 0.56);
    g.fillStyle = '#30383e'; g.fillRect(cx - 2*r, cy - 2*r, 4*r, 4*r);
    g.fillStyle = '#869197'; g.fillRect(cx - r, cy - r, 2*r, 2*r);
    g.fillStyle = '#4b555c'; g.fillRect(cx - r, cy, 2*r, r);
  }
  for (let i = 0; i < w / 7; i++) {
    g.fillStyle = 'rgba(226,230,221,0.32)';
    g.fillRect(Math.floor(random()*w), Math.floor(h*(0.9+random()*0.09)), 1+random()*density*2, 1);
  }
  g.restore();
};
VD.paint = function (g, gg, mat, X, Y, W, H, face, info, rnd, R, opts) {
  if (info.m === 'door' && face !== 'up' && face !== 'down') {
    VD.paintDoorEdge(g, X, Y, W, H, R, rnd);
    return;
  }
  const base = mat.c;
  const vert = face !== 'up' && face !== 'down';
  // base with gentle vertical gradient
  const grd = g.createLinearGradient(0, Y, 0, Y + H);
  grd.addColorStop(0, VD.shade(base, vert ? 0.06 : 0.02));
  grd.addColorStop(1, VD.shade(base, vert ? -0.1 : -0.04));
  g.fillStyle = grd; g.fillRect(X, Y, W, H);
  // noise
  const nz = mat.noise == null ? 0.05 : mat.noise;
  if (nz > 0) for (let i = 0; i < W * H / 3; i++) {
    const x = X + Math.floor(rnd() * W), y = Y + Math.floor(rnd() * H), k = (rnd() - 0.5) * 2 * nz;
    g.fillStyle = k > 0 ? 'rgba(255,255,255,' + k + ')' : 'rgba(0,0,0,' + (-k) + ')'; g.fillRect(x, y, 1, 1);
  }
  const st = mat.style || 'panel';
  if (st === 'brushed') {
    for (let y = Y; y < Y + H; y++) { g.fillStyle = 'rgba(255,255,255,' + (rnd() * 0.08) + ')'; g.fillRect(X, y, W, 1); }
  }
  if (st === 'tile') { // Voidcraft hull block look: 3 x 3 plates per 16 units, 1-unit dark seams, corner rivets
    const c2 = mat.c2 || '#323840', P16 = 16 * R;
    g.fillStyle = c2;
    for (let u = 0; u * R < W; u++) if ([0, 5, 10, 15].includes(u % 16)) g.fillRect(X + u * R, Y, R, H);
    for (let v = 0; v * R < H; v++) if ([0, 5, 10, 15].includes(v % 16)) g.fillRect(X, Y + v * R, W, R);
    g.fillStyle = mat.rivet || '#d6dce4';
    for (let bx = 0; bx < W; bx += P16) for (let by = 0; by < H; by += P16)
      for (const [rx, ry] of [[2, 2], [13, 2], [2, 13], [13, 13]]) if (bx + rx * R < W && by + ry * R < H) g.fillRect(X + bx + rx * R, Y + by + ry * R, R, R);
  }
  if (st === 'hazard' || info.deco === 'hazard') {
    g.save(); g.beginPath(); g.rect(X, Y, W, H); g.clip(); g.fillStyle = mat.c2 || '#1a1a1a';
    const sw = 3 * R;
    for (let k = -H; k < W + H; k += sw * 2) { g.beginPath(); g.moveTo(X + k, Y + H); g.lineTo(X + k + sw, Y + H);
      g.lineTo(X + k + sw + H, Y); g.lineTo(X + k + H, Y); g.fill(); }
    g.restore();
  }
  if (st === 'vent' || info.deco === 'vent') {
    const n = Math.max(2, Math.floor((vert ? H : H) / (R * 0.75)));
    for (let i = 1; i < n; i++) { const y = Y + Math.round(i * H / n);
      g.fillStyle = 'rgba(0,0,0,0.55)'; g.fillRect(X + R * 0.3, y - 1, W - R * 0.6, Math.max(1, R / 3));
      g.fillStyle = 'rgba(255,255,255,0.12)'; g.fillRect(X + R * 0.3, y + 1, W - R * 0.6, 1); }
  }
  if (st === 'grille') {
    for (let x = X + 2; x < X + W - 1; x += 3) { g.fillStyle = 'rgba(0,0,0,0.6)'; g.fillRect(x, Y + 1, 1, H - 2); }
  }
  if (st === 'ribbed') {
    for (let x = X; x < X + W; x += R) { g.fillStyle = 'rgba(0,0,0,0.35)'; g.fillRect(x, Y, 1, H); }
    for (let y = Y; y < Y + H; y += R) { g.fillStyle = 'rgba(0,0,0,0.35)'; g.fillRect(X, y, W, 1); }
  }
  if (st === 'lens' || st === 'glow' || st === 'nozzle') {
    const cx = X + W / 2, cy = Y + H / 2, rad = Math.max(W, H) * 0.62;
    const rg = g.createRadialGradient(cx, cy, 0, cx, cy, rad);
    if (st === 'nozzle') { rg.addColorStop(0, mat.core || '#fff'); rg.addColorStop(0.35, mat.glow || base);
      rg.addColorStop(0.75, VD.shade(base, -0.3)); rg.addColorStop(1, '#0c0e10'); }
    else if (st === 'lens') { rg.addColorStop(0, mat.core || '#fff'); rg.addColorStop(0.25, mat.glow || base);
      rg.addColorStop(0.7, VD.shade(base, -0.45)); rg.addColorStop(1, '#05070a'); }
    else { rg.addColorStop(0, mat.core || VD.shade(base, 0.6)); rg.addColorStop(1, base); }
    g.fillStyle = rg; g.fillRect(X, Y, W, H);
    if (st === 'lens' && W > 6) { g.fillStyle = 'rgba(255,255,255,0.75)'; g.fillRect(X + W * 0.25, Y + H * 0.22, Math.max(1, W * 0.12), Math.max(1, H * 0.12)); }
  }
  // decorations
  const d = info.deco || '';
  if (d.startsWith('stripe')) { // stripe:<color>:<frac>
    const p = d.split(':'); g.fillStyle = p[1]; const fr = +(p[2] || 0.25);
    g.fillRect(X, Y + Math.round(H * (0.5 - fr / 2)), W, Math.max(1, Math.round(H * fr)));
  }
  if (d.startsWith('pips') && (face === 'up' || vert)) { // pips:<n>:<color>
    const p = d.split(':'), n = +p[1]; const s = Math.max(2, Math.round(R * 0.8));
    for (let i = 0; i < n; i++) { g.fillStyle = p[2]; g.fillRect(X + R + i * (s + R * 0.6), Y + R, s, s);
      g.fillStyle = 'rgba(0,0,0,0.5)'; g.fillRect(X + R + i * (s + R * 0.6), Y + R + s, s, 1); }
  }
  if (d.startsWith('text') && (face === (d.split(':')[3] || face))) { // text:<str>:<color>:<face>
    const p = d.split(':'); g.fillStyle = p[2]; g.font = 'bold ' + Math.max(7, Math.round(Math.min(H * 0.55, R * 2.6))) + 'px monospace';
    g.textBaseline = 'middle'; g.textAlign = 'center'; g.fillText(p[1], X + W / 2, Y + H / 2 + 1);
  }
  if (d.startsWith('chevron') && vert) {
    const p = d.split(':'); g.fillStyle = p[1]; const n = +(p[2] || 1);
    for (let i = 0; i < n; i++) { const cx = X + W * (0.3 + i * 0.2), cy = Y + H / 2, s = Math.min(W, H) * 0.3;
      g.beginPath(); g.moveTo(cx - s * 0.3, cy - s); g.lineTo(cx + s * 0.4, cy); g.lineTo(cx - s * 0.3, cy + s);
      g.lineTo(cx - s * 0.05, cy + s); g.lineTo(cx + s * 0.65, cy); g.lineTo(cx - s * 0.05, cy - s); g.fill(); }
  }
  // panel seams, bevel light, rivets
  if (st !== 'glow' && st !== 'lens' && mat.seam !== false) {
    g.fillStyle = 'rgba(0,0,0,' + (mat.seamA || 0.34) + ')';
    g.fillRect(X, Y, W, 1); g.fillRect(X, Y + H - 1, W, 1); g.fillRect(X, Y, 1, H); g.fillRect(X + W - 1, Y, 1, H);
    g.fillStyle = 'rgba(255,255,255,0.22)'; g.fillRect(X + 1, Y + 1, W - 2, 1); g.fillRect(X + 1, Y + 1, 1, H - 2);
    g.fillStyle = 'rgba(0,0,0,0.18)'; g.fillRect(X + 1, Y + H - 2, W - 2, 1); g.fillRect(X + W - 2, Y + 1, 1, H - 2);
    if ((st === 'panel' || st === 'armor') && W >= 5 * R && H >= 3 * R) {
      // sub panel line
      const vx = X + Math.round(W * (0.35 + rnd() * 0.3));
      g.fillStyle = 'rgba(0,0,0,0.22)'; g.fillRect(vx, Y + 2, 1, H - 4);
      g.fillStyle = 'rgba(255,255,255,0.15)'; g.fillRect(vx + 1, Y + 2, 1, H - 4);
      if (H >= 5 * R) { const hy = Y + Math.round(H * (0.4 + rnd() * 0.2));
        g.fillStyle = 'rgba(0,0,0,0.28)'; g.fillRect(X + 2, hy, vx - X - 2, 1); }
    }
    if ((st === 'panel' || st === 'armor' || st === 'metal') && W >= 3 * R && H >= 2.5 * R) {
      const rv = Math.max(1, Math.round(R / 3)), m = Math.round(R * 0.6);
      for (const [x, y] of [[X + m, Y + m], [X + W - m - rv, Y + m], [X + m, Y + H - m - rv], [X + W - m - rv, Y + H - m - rv]]) {
        g.fillStyle = 'rgba(0,0,0,0.45)'; g.fillRect(x, y, rv + 1, rv + 1);
        g.fillStyle = 'rgba(255,255,255,0.35)'; g.fillRect(x, y, rv, rv);
      }
    }
    if (mat.grime && vert) { const gr = g.createLinearGradient(0, Y + H * 0.6, 0, Y + H);
      gr.addColorStop(0, 'rgba(40,30,20,0)'); gr.addColorStop(1, 'rgba(40,30,20,' + mat.grime + ')'); g.fillStyle = gr; g.fillRect(X, Y, W, H); }
  }
  // emissive layer
  if (mat.emissive) {
    if (st === 'nozzle' || st === 'lens') {
      const cx = X + W / 2, cy = Y + H / 2, rad = Math.max(W, H) * 0.55;
      const rg = gg.createRadialGradient(cx, cy, 0, cx, cy, rad);
      rg.addColorStop(0, mat.core || '#fff'); rg.addColorStop(0.4, mat.glow || base); rg.addColorStop(1, 'rgba(0,0,0,0)');
      gg.fillStyle = rg; gg.fillRect(X, Y, W, H);
    } else { gg.drawImage(g.canvas, X, Y, W, H, X, Y, W, H); }
  }
  if (d.startsWith('stripe') && (opts.glowStripe || '') === d.split(':')[1]) {
    const p = d.split(':'); const fr = +(p[2] || 0.25);
    gg.fillStyle = p[1]; gg.fillRect(X, Y + Math.round(H * (0.5 - fr / 2)), W, Math.max(1, Math.round(H * fr)));
  }
};

// ---------------------------------------------------------------- animation
VD.anim = function (name, len, loop, tracks) {
  const old = Animation.all.find((a) => a.name === name); if (old) old.remove(false);
  const a = new Animation({ name, length: len, loop: loop || 'loop', snapping: 24 }).add(false);
  for (const bone in tracks) {
    const grp = VD.groups[bone] || Group.all.find((g) => g.name === bone);
    if (!grp) throw new Error('anim ' + name + ': no bone ' + bone);
    const ba = a.getBoneAnimator(grp);
    for (const ch in tracks[bone]) for (const k of tracks[bone][ch]) {
      ba.addKeyframe({ channel: ch, time: Math.round(k[0] * 24) / 24, interpolation: k[2] || 'catmullrom',
        data_points: [{ x: k[1][0], y: k[1][1], z: k[1][2] }] });
    }
  }
  return a;
};

// ---------------------------------------------------------------- capture
VD.hideHelpers = function () {
  try { if (window.three_grid) three_grid.visible = false; } catch (e) {}
  try { Canvas.scene.children.forEach((c) => { if (c.name === 'grid_group' || c.type === 'GridHelper') c.visible = false; }); } catch (e) {}
  try { unselectAllElements(); } catch (e) {}
  try { Outliner.selected.length = 0; Group.all.forEach((g) => g.unselect && g.unselect()); } catch (e) {}
};
VD.cam = function (pos, tgt, fov) {
  const p = window.main_preview || Preview.selected;
  if (fov) { p.camera.fov = fov; p.camera.updateProjectionMatrix(); }
  p.camera.position.set(pos[0], pos[1], pos[2]); p.controls.target.set(tgt[0], tgt[1], tgt[2]);
  p.camera.lookAt(tgt[0], tgt[1], tgt[2]); p.controls.update();
};
VD.shot = function (path) {
  const p = window.main_preview || Preview.selected; p.render();
  const url = p.canvas.toDataURL('image/png');
  Blockbench.writeFile(path, { content: url, savetype: 'image' });
  return path;
};
VD.pose = function (animName, t) {
  const a = Animation.all.find((x) => x.name === animName);
  if (Modes.selected.id !== 'animate') Modes.options.animate.select();
  a.select(); Timeline.setTime(t); Animator.preview();
};
VD.defaultPose = function () { if (Modes.selected.id !== 'animate') Modes.options.animate.select(); Animator.showDefaultPose(); };
VD.restPose = function () { Modes.options.edit.select(); Timeline.setTime(0); Canvas.updateAll(); };
VD.frames = function (seq, fps, dir, pos, tgt, startIndex, orbit) {
  // seq: [[animName, from, to], ...]; writes frame_%04d.png
  let i = startIndex || 0; const files = [];
  for (const [an, a0, a1] of seq) {
    for (let t = a0; t <= a1 + 1e-6; t += 1 / fps) {
      VD.pose(an, Math.min(t, a1));
      let P = pos;
      if (orbit) { const ang = orbit * i / fps; const dx = pos[0] - tgt[0], dz = pos[2] - tgt[2];
        P = [tgt[0] + dx * Math.cos(ang) - dz * Math.sin(ang), pos[1], tgt[2] + dx * Math.sin(ang) + dz * Math.cos(ang)]; }
      VD.cam(P, tgt);
      files.push(VD.shot(dir + '/frame_' + String(i).padStart(4, '0') + '.png')); i++;
    }
  }
  return { count: files.length, next: i };
};
VD.writeText = function (path, obj) {
  Blockbench.writeFile(path, { content: typeof obj === 'string' ? obj : JSON.stringify(obj, null, 2), savetype: 'text' });
};
return { ok: true };
