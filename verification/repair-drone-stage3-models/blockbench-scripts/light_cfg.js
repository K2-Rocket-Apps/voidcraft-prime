VD.CFG = {
  id: 'repair_drone_light',
  states: ['docked_idle', 'startup', 'launch', 'flight_hover', 'flight_forward', 'inspect_scan', 'tool_deploy', 'weld_repair',
    'component_repair', 'tool_retract', 'dock_approach', 'dock_clamp', 'emergency_recall', 'damaged_limp', 'shutdown'],
  arms: [{ side: 'right', tool: 'weld' }, { side: 'left', tool: 'scan' }],
  thrusters: [{ bone: 'thruster_right', flame: 'thruster_right_flame' }, { bone: 'thruster_left', flame: 'thruster_left_flame' }],
  rear: { bone: 'booster', flame: 'booster_flame', gain: 1.1 },
  pylons: ['pylon_right', 'pylon_left'], skids: ['skid_right', 'skid_left'], hatches: ['hatch_right', 'hatch_left'],
  tips: ['arm_right_tool_tip', 'arm_left_tool_tip'], weldTips: ['arm_right_tool_tip'], scanTips: ['arm_left_tool_tip'],
  eye: 'sensor_head', iris: 'sensor_iris', latch: 'dock_latch', antenna: 'antenna',
};
return { cfg: VD.CFG.id };
