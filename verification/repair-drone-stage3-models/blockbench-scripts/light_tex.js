const M = {
  hull: { c: '#dfe4e8', style: 'panel', grime: 0.12 },
  hull2: { c: '#a9b3bc', style: 'panel' },
  accent: { c: '#1aaec2', style: 'armor' },
  accent2: { c: '#13889a', style: 'armor' },
  dark: { c: '#2d343b', style: 'panel' },
  metal: { c: '#7d8892', style: 'brushed' },
  chrome: { c: '#c5ced5', style: 'brushed', noise: 0.03 },
  vent: { c: '#2a3036', style: 'vent' },
  grille: { c: '#1c2126', style: 'grille' },
  rubber: { c: '#24282c', style: 'flat', noise: 0.08, seam: false },
  hazard: { c: '#f2c21b', c2: '#1b1b1b', style: 'hazard' },
  lens: { c: '#1fd0ea', core: '#f0ffff', glow: '#62f3ff', style: 'lens', emissive: true },
  glow: { c: '#6ff4ff', core: '#effeff', style: 'glow', emissive: true },
  glow_white: { c: '#fff3cf', core: '#ffffff', style: 'glow', emissive: true },
  glow_red: { c: '#ff4636', core: '#ffc0b0', style: 'glow', emissive: true },
  nozzle: { c: '#25cfe6', core: '#f2ffff', glow: '#69f5ff', style: 'nozzle', emissive: true },
};
return VD.texture({ name: params.name, materials: M, sizes: [128, 256], density: params.density || 8 });
