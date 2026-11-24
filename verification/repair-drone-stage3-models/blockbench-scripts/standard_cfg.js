const TH = [];
for (const fr of ['front', 'rear']) for (const s of ['right', 'left']) TH.push({ bone: 'thruster_' + fr + '_' + s, flame: 'thruster_' + fr + '_' + s + '_flame' });
const turret = (tr, h, keys) => h.add(tr, 'sensor_turret', 'rotation', keys.map(([t, y]) => h.k(t, [0, y, 0])));
VD.CFG = {
  id: 'repair_drone_standard',
  states: ['docked_idle', 'startup', 'launch', 'flight_hover', 'flight_forward', 'inspect_scan', 'tool_deploy', 'weld_repair',
    'component_repair', 'tool_retract', 'dock_approach', 'dock_clamp', 'emergency_recall', 'damaged_limp', 'shutdown'],
  arms: [{ side: 'right', tool: 'weld' }, { side: 'left', tool: 'scan' }],
  armPoses: { FOLD: [10, -168, 24, 0, 0], WORK: [-26, 12, 16, 9, 0] },
  thrusters: TH,
  pylons: ['boom_front_right', 'boom_front_left', 'boom_rear_right', 'boom_rear_left'], pylonFold: 28,
  skids: ['skid_right', 'skid_left'], hatches: ['hatch_right', 'hatch_left'],
  tips: ['arm_right_tool_tip', 'arm_left_tool_tip'], weldTips: ['arm_right_tool_tip'], scanTips: ['arm_left_tool_tip'],
  eye: 'sensor_head', iris: 'sensor_iris', latch: 'dock_spine', antenna: 'antenna',
  extra: {
    startup: (tr, h) => { turret(tr, h, [[0, 0], [1.0, 0], [1.5, 60], [2.0, -60], [2.5, 0]]);
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, 0])]); h.add(tr, 'arm_left_probe', 'position', [h.k(0, [0, 0, 0])]); },
    launch: (tr, h) => turret(tr, h, [[0, 0], [2, 0]]),
    flight_forward: (tr, h) => turret(tr, h, [[0, 0], [1.5, 0]]),
    tool_deploy: (tr, h) => {
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, 0]), h.k(0.85, [0, 0, 0]), h.k(1.1, [0, 0, -0.9]), h.k(h.L, [0, 0, -0.8])]);
      h.add(tr, 'arm_left_probe', 'position', [h.k(0, [0, 0, 0]), h.k(0.85, [0, 0, 0]), h.k(1.1, [0, 0, -0.7]), h.k(h.L, [0, 0, -0.6])]);
      h.add(tr, 'arm_left_finger_upper', 'rotation', [h.k(0, [0, 0, 0]), h.k(0.9, [0, 0, 0]), h.k(h.L, [22, 0, 0])]);
      h.add(tr, 'arm_left_finger_lower', 'rotation', [h.k(0, [0, 0, 0]), h.k(0.9, [0, 0, 0]), h.k(h.L, [-22, 0, 0])]);
      turret(tr, h, [[0, 0], [h.L, 0]]); },
    weld_repair: (tr, h) => {
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, -0.8]), h.k(1, [0, 0, -0.95]), h.k(2, [0, 0, -0.8])]);
      h.add(tr, 'arm_left_probe', 'position', [h.k(0, [0, 0, -0.6])]);
      h.add(tr, 'arm_left_finger_upper', 'rotation', [h.k(0, [22, 0, 0])]); h.add(tr, 'arm_left_finger_lower', 'rotation', [h.k(0, [-22, 0, 0])]);
      turret(tr, h, [[0, -8], [1, -12], [2, -8]]); },
    component_repair: (tr, h) => {
      const sp = []; for (let i = 0; i <= 12; i++) sp.push(h.lin(i * 0.25, [-i * 120, 0, 0]));
      h.add(tr, 'arm_right_cutter', 'rotation', sp);
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, 0])]);
      h.add(tr, 'arm_left_finger_upper', 'rotation', [h.k(0, [24, 0, 0]), h.k(0.6, [4, 0, 0]), h.k(1.5, [4, 0, 0]), h.k(2.1, [24, 0, 0]), h.k(3, [24, 0, 0])]);
      h.add(tr, 'arm_left_finger_lower', 'rotation', [h.k(0, [-24, 0, 0]), h.k(0.6, [-4, 0, 0]), h.k(1.5, [-4, 0, 0]), h.k(2.1, [-24, 0, 0]), h.k(3, [-24, 0, 0])]);
      h.add(tr, 'arm_left_probe', 'position', [h.k(0, [0, 0, 0])]);
      h.add(tr, 'cargo_hatch', 'rotation', [h.k(0, [0, 0, 0]), h.k(0.4, [-72, 0, 0]), h.k(2.4, [-72, 0, 0]), h.k(2.8, [2, 0, 0]), h.k(3, [0, 0, 0])]);
      turret(tr, h, [[0, -8], [0.6, -17], [1.5, -17], [2.2, -6], [3, -8]]); },
    tool_retract: (tr, h) => {
      h.add(tr, 'arm_right_welder', 'position', [h.k(0, [0, 0, -0.8]), h.k(0.25, [0, 0, 0])]);
      h.add(tr, 'arm_left_probe', 'position', [h.k(0, [0, 0, -0.6]), h.k(0.25, [0, 0, 0])]);
      h.add(tr, 'arm_left_finger_upper', 'rotation', [h.k(0, [22, 0, 0]), h.k(0.25, [0, 0, 0])]);
      h.add(tr, 'arm_left_finger_lower', 'rotation', [h.k(0, [-22, 0, 0]), h.k(0.25, [0, 0, 0])]); },
    dock_clamp: (tr, h) => turret(tr, h, [[0, 0], [h.L, 0]]),
    emergency_recall: (tr, h) => turret(tr, h, [[0, 0], [0.5, 180], [1.0, 360]].map(([t, y]) => [t, y])),
    damaged_limp: (tr, h) => { turret(tr, h, [[0, 20], [0.9, 24], [1.0, -10], [2.5, 20]]);
      h.add(tr, 'arm_left_finger_upper', 'rotation', [h.k(0, [30, 0, 0]), h.k(1.25, [10, 0, 0]), h.k(h.L, [30, 0, 0])]); },
    shutdown: (tr, h) => turret(tr, h, [[0, 0], [1.2, 0], [1.8, 12], [h.L, 10]]),
  },
};
return { cfg: VD.CFG.id };
