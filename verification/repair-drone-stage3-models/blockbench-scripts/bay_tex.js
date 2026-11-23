// Drone-bay palettes. params.palette: 'endeavour' | 'endeavour_capital' | 'strake' | 'bastion'
const P = params.palette || 'endeavour';
const door = {
  endeavour: { c: '#8e96a0', c2: '#323840', style: 'tile', seam: false, noise: 0.03 },
  endeavour_capital: { c: '#b5bbc3', style: 'panel', grime: 0.08 },
  strake: { c: '#8e96a0', c2: '#323840', style: 'tile', seam: false, noise: 0.03 },
  bastion: { c: '#8e96a0', c2: '#323840', style: 'tile', seam: false, noise: 0.03 },
}[P];
const M = {
  door, hull2: { c: P === 'endeavour_capital' ? '#80878f' : '#4f555d', style: 'panel', grime: 0.1 },
  cradle: { c: P === 'endeavour_capital' ? '#9aa1a9' : '#5d646c', style: 'panel', grime: 0.12 },
  armor: { c: '#51575f', style: 'armor', grime: 0.14 }, liner: { c: '#6c737c', style: 'panel' },
  marking: { c: '#1c2026', style: 'flat', seam: false, noise: 0.02 },
  dark: { c: '#24282e', style: 'panel' }, metal: { c: '#7a838b', style: 'brushed' }, chrome: { c: '#c8cfd4', style: 'brushed', noise: 0.03 },
  rubber: { c: '#202326', style: 'flat', noise: 0.08, seam: false }, hazard: { c: '#f0c21a', c2: '#1b1b1b', style: 'hazard' },
  vent: { c: '#2a2e33', style: 'vent' }, grille: { c: '#1d2024', style: 'grille' },
  glow_green: { c: '#5dff8a', core: '#eaffee', style: 'glow', emissive: true },
  glow_amber: { c: '#ffb043', core: '#fff3d0', style: 'glow', emissive: true },
  glow_red: { c: '#ff3b2e', core: '#ffc8bc', style: 'glow', emissive: true },
  glow_white: { c: '#f4f7ff', core: '#ffffff', style: 'glow', emissive: true },
};
let r;
try { r = VD.texture({ name: params.name, materials: M, sizes: [256], density: 4 }); }
catch (e) { r = VD.texture({ name: params.name, materials: M, sizes: [512], density: 2 }); }
return r;
