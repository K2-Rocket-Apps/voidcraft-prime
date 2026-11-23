// CAPITAL palette: gunmetal hull, crimson armour, gold trim, ice-blue sensors, red-orange heavy plasma engines.
const M = {
  hull: { c: '#4d545d', style: 'panel', grime: 0.2 },
  hull2: { c: '#30353c', style: 'panel', grime: 0.12 },
  accent: { c: '#a3242b', style: 'armor', grime: 0.12 },
  accent2: { c: '#6e171d', style: 'armor' },
  gold: { c: '#d1a03a', style: 'brushed', noise: 0.04 },
  dark: { c: '#1d2025', style: 'panel' },
  metal: { c: '#6d757e', style: 'brushed' },
  chrome: { c: '#bfc7cd', style: 'brushed', noise: 0.03 },
  vent: { c: '#22262b', style: 'vent' },
  grille: { c: '#16191d', style: 'grille' },
  rubber: { c: '#1f2124', style: 'flat', noise: 0.08, seam: false },
  hazard: { c: '#e8b21c', c2: '#141414', style: 'hazard' },
  lens: { c: '#47b8ff', core: '#f2fbff', glow: '#8fdcff', style: 'lens', emissive: true },
  glow_blue: { c: '#7fd4ff', core: '#f0fbff', style: 'glow', emissive: true },
  glow_white: { c: '#f4f7ff', core: '#ffffff', style: 'glow', emissive: true },
  glow_red: { c: '#ff3b2e', core: '#ffc0b0', style: 'glow', emissive: true },
  glow_gold: { c: '#ffc24a', core: '#fff4cf', style: 'glow', emissive: true },
  glow_flame: { c: '#ff6a32', core: '#fff0d8', style: 'glow', emissive: true },
  nozzle: { c: '#ff6a32', core: '#fff1dc', glow: '#ff9a50', style: 'nozzle', emissive: true },
};
return VD.texture({ name: params.name, materials: M, sizes: [128, 256], density: params.density || 8 });
