const TH = [];
for (const fr of ['front', 'rear']) for (const s of ['right', 'left']) TH.push({ bone: 'thruster_' + fr + '_' + s, flame: 'thruster_' + fr + '_' + s + '_flame' });
const turret = (tr, h, keys) => h.add(tr, 'sensor_turret', 'rotation', keys.map(([t, y]) => h.k(t, [0, y, 0])));
const mast = (tr, h, keys) => h.add(tr, 'sensor_array', 'rotation', keys.map(([t, y]) => h.lin(t, [0, y, 0])));
const spin = (L, rate) => { const o = []; for (let i = 0; i <= 8; i++) o.push([i * L / 8, i * rate * L / 8]); return o; };
const grip = (tr, h, keys) => { keys.forEach(([t, a]) => {
  h.add(tr, 'arm_left_finger_upper', 'rotation', [h.k(t, [a, 0, 0])]); h.add(tr, 'arm_left_finger_lower', 'rotation', [h.k(t, [-a, 0, 0])]);
  h.add(tr, 'arm_left_thumb', 'rotation', [h.k(t, [0, a, 0])]); }); };
const diag = (tr, h, keys) => h.add(tr, 'arm_aux_left_array', 'rotation', keys.map(([t, a]) => h.k(t, [a, 0, 0])));
const AUX = [62, 0, -30, -6, 0];
VD.CFG = {
  id: 'repair_drone_capital',
  states: ['docked_idle', 'startup', 'launch', 'flight_hover', 'flight_forward', 'inspect_scan', 'tool_deploy', 'weld_repair',
    'component_repair', 'tool_retract', 'dock_approach', 'dock_clamp', 'emergency_recall', 'damaged_limp', 'shutdown'],
  arms: [{ side: 'right', tool: 'weld' }, { side: 'left', tool: 'grip', lead: true, limp: true },
    { name: 'arm_aux_right', k: 1, tool: 'cut', off: AUX }, { name: 'arm_aux_left', k: -1, tool: 'scan', twist: true, off: AUX }],
  armPoses: { FOLD: [10, -168, 24, 0, 0], WORK: [-22, 10, 16, 10, 0] },
  thrusters: TH,
  pylons: ['boom_front_right', 'boom_front_left', 'boom_rear_right', 'boom_rear_left'], pylonFold: 75,
  skids: ['skid_right', 'skid_left'], hatches: ['hatch_right', 'hatch_left'], skidFold: 50,
  tips: ['arm_right_tool_tip', 'arm_left_tool_tip', 'arm_aux_right_tool_tip', 'arm_aux_left_tool_tip'],
  weldTips: ['arm_right_tool_tip'], scanTips: ['arm_aux_left_tool_tip'],
  eye: 'sensor_head', iris: 'sensor_iris', latch: 'dock_spine', antenna: 'antenna', rear: { flame: 'main_engines_flame', gain: 1.1 },
  extra: {
    startup: (tr, h) => { turret(tr, h, [[0, 0], [1.0, 0], [1.5, 70], [2.0, -70], [2.5, 0]]); mast(tr, h, [[0, 0], [1.2, 0], [2.5, 360]]);
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, 0])]); grip(tr, h, [[0, 0]]); diag(tr, h, [[0, -80]]); },
    launch: (tr, h) => { turret(tr, h, [[0, 0], [2, 0]]); mast(tr, h, spin(2, 180)); diag(tr, h, [[0, -80]]); },
    docked_idle: (tr, h) => { mast(tr, h, [[0, 0], [4, 0]]); diag(tr, h, [[0, -80]]); },
    flight_hover: (tr, h) => { mast(tr, h, spin(3, 120)); diag(tr, h, [[0, -80]]); },
    flight_forward: (tr, h) => { turret(tr, h, [[0, 0], [1.5, 0]]); mast(tr, h, spin(1.5, 240)); diag(tr, h, [[0, -80]]); },
    inspect_scan: (tr, h) => { mast(tr, h, spin(3, 240)); diag(tr, h, [[0, 0]]); },
    tool_deploy: (tr, h) => {
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, 0]), h.k(0.85, [0, 0, 0]), h.k(1.1, [0, 0, -1.4]), h.k(h.L, [0, 0, -1.2])]);
      grip(tr, h, [[0, 0], [0.9, 0], [h.L, 26]]); diag(tr, h, [[0, -80], [0.8, -80], [h.L, 0]]);
      turret(tr, h, [[0, 0], [h.L, 0]]); },
    weld_repair: (tr, h) => {
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, -1.2]), h.k(1, [0, 0, -1.45]), h.k(2, [0, 0, -1.2])]);
      grip(tr, h, [[0, 26]]); diag(tr, h, [[0, 0]]); mast(tr, h, spin(2, 90));
      turret(tr, h, [[0, -8], [1, -12], [2, -8]]); },
    component_repair: (tr, h) => {
      const sp = []; for (let i = 0; i <= 12; i++) sp.push(h.lin(i * 0.25, [0, 0, -i * 120]));
      h.add(tr, 'arm_aux_right_coil', 'rotation', sp);
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, 0])]);
      grip(tr, h, [[0, 28], [0.6, 4], [1.5, 4], [2.1, 28], [3, 28]]); diag(tr, h, [[0, 0]]); mast(tr, h, spin(3, 120));
      turret(tr, h, [[0, -8], [0.6, -17], [1.5, -17], [2.2, -6], [3, -8]]); },
    tool_retract: (tr, h) => {
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, -1.2]), h.k(0.25, [0, 0, 0])]);
      grip(tr, h, [[0, 26], [0.25, 0]]); diag(tr, h, [[0, 0], [0.3, -80]]); },
    dock_approach: (tr, h) => { mast(tr, h, [[0, 0], [2.5, 0]]); diag(tr, h, [[0, -80]]); },
    dock_clamp: (tr, h) => { diag(tr, h, [[0, -80]]); turret(tr, h, [[0, 0], [h.L, 0]]); mast(tr, h, [[0, 0], [h.L, 0]]); },
    emergency_recall: (tr, h) => { diag(tr, h, [[0, -80]]); turret(tr, h, [[0, 0], [0.5, 180], [1.0, 360]]); mast(tr, h, spin(1, 720)); },
    damaged_limp: (tr, h) => { diag(tr, h, [[0, -80]]); turret(tr, h, [[0, 20], [0.9, 24], [1.0, -10], [2.5, 20]]); grip(tr, h, [[0, 34], [1.25, 12], [h.L, 34]]);
      h.add(tr, 'sensor_array', 'rotation', [h.k(0, [0, 30, 6]), h.k(1.2, [0, 34, 9]), h.k(h.L, [0, 30, 6])]); },
    shutdown: (tr, h) => { diag(tr, h, [[0, -80]]); turret(tr, h, [[0, 0], [1.2, 0], [1.8, 12], [h.L, 10]]); mast(tr, h, [[0, 0], [h.L, 0]]); },
  },
};
return { cfg: VD.CFG.id };
