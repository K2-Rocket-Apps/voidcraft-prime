// STANDARD repair drone: armoured industrial maintenance drone evolved from the approved PoC.
VD.reset();
const B = VD.box, MB = VD.mbox, O = VD.oct, MO = VD.moct, G = VD.group, MG = VD.mgroup;
G('root', [0, 0, 0]);
G('body', [0, 9, 0], 'root');
G('chassis', [0, 9, 0], 'body');
G('sensor_turret', [0, 12.4, -2.5], 'chassis');
G('sensor_head', [0, 13.5, -2.6], 'sensor_turret');
G('sensor_iris', [0, 13.5, -4.3], 'sensor_head');
G('dock_spine', [0, 12.3, 3.0], 'chassis');
G('antenna', [3.0, 12.3, 4.2], 'chassis');
G('cargo_hatch', [0, 11.75, 5.95], 'chassis');
MG('hatch_{s}', [3.7, 5.35, -3.0], 'chassis');
MG('skid_{s}', [3.6, 6.0, 1.5], 'chassis');
for (const fr of ['front', 'rear']) {
  const z = fr === 'front' ? -4.6 : 4.6;
  MG('boom_' + fr + '_{s}', [5.2, 9.6, z], 'chassis');
  MG('thruster_' + fr + '_{s}', [8.3, 9.4, z], 'boom_' + fr + '_{s}');
  MG('thruster_' + fr + '_{s}_flame', [8.3, 7.2, z], 'thruster_' + fr + '_{s}');
}
MG('arm_{s}_shoulder', [3.4, 6.6, -4.8], 'chassis');
MG('arm_{s}_upper', [3.4, 6.6, -4.8], 'arm_{s}_shoulder');
MG('arm_{s}_fore', [3.4, 6.6, -9.2], 'arm_{s}_upper');
MG('arm_{s}_wrist', [3.4, 6.6, -12.8], 'arm_{s}_fore');
MG('arm_{s}_tool', [3.4, 6.6, -13.7], 'arm_{s}_wrist');
G('arm_right_welder', [3.4, 6.95, -14.9], 'arm_right_tool');
G('arm_right_tool_tip', [3.4, 6.95, -16.15], 'arm_right_welder');
G('arm_right_cutter', [3.4, 6.15, -15.15], 'arm_right_tool');
G('arm_left_finger_upper', [-3.4, 7.05, -14.7], 'arm_left_tool');
G('arm_left_finger_lower', [-3.4, 6.15, -14.7], 'arm_left_tool');
G('arm_left_probe', [-3.4, 6.6, -14.7], 'arm_left_tool');
G('arm_left_tool_tip', [-3.4, 6.6, -15.75], 'arm_left_probe');

// ---- armoured hull
B('hull_core', 'chassis', [0, 9, 0], [10, 4.6, 12], 'hull');
B('hull_belly', 'chassis', [0, 6.5, 0], [8.6, 1.0, 10.6], 'hull2');
B('hull_keel', 'chassis', [0, 5.8, 0.5], [6.2, 0.7, 8.4], 'vent');
B('hull_deck', 'chassis', [0, 11.55, 0.4], [8.6, 0.8, 10.6], 'hull');
B('hull_spine', 'chassis', [0, 12.05, 1.6], [4.4, 0.4, 6.6], 'accent', { deco: 'pips:2:#fff1e0' });
B('hull_nose', 'chassis', [0, 8.8, -6.4], [8.4, 3.8, 1.0], 'hull');
B('hull_glacis', 'chassis', [0, 11.0, -5.75], [8.4, 0.8, 2.0], 'hull2', { rot: [-35, 0, 0] });
B('hull_chin', 'chassis', [0, 6.75, -6.15], [7.0, 1.0, 1.1], 'hull2', { rot: [30, 0, 0] });
B('nose_hazard', 'chassis', [0, 7.3, -7.02], [6.0, 0.5, 0.2], 'hazard');
B('nose_band', 'chassis', [0, 8.75, -7.02], [5.0, 1.7, 0.24], 'dark');
B('nose_band_grille', 'chassis', [0, 8.75, -7.18], [4.2, 1.1, 0.1], 'grille');
MB('headlight', 'chassis', [3.35, 9.95, -7.05], [1.3, 0.55, 0.2], 'glow_white');
MB('headlight_hood', 'chassis', [3.35, 10.35, -7.1], [1.5, 0.22, 0.4], 'dark');
MB('nose_rib', 'chassis', [3.75, 8.4, -7.05], [0.7, 2.4, 0.3], 'accent');
B('nose_lip', 'chassis', [0, 10.62, -7.0], [8.0, 0.3, 0.3], 'accent');
MB('running_light', 'chassis', [4.3, 10.55, -6.7], [0.45, 0.45, 0.3], 'glow_amber');
MB('side_armor', 'chassis', [5.15, 9.25, -0.8], [0.5, 3.4, 7.6], 'accent', { deco: 'text:S-2:#2b2f34' });
MB('side_armor_trim', 'chassis', [5.2, 10.85, -0.8], [0.45, 0.3, 7.0], 'hazard');
MB('side_skirt', 'chassis', [5.1, 7.05, 0.2], [0.4, 0.9, 10.2], 'dark');
MB('side_vent', 'chassis', [5.15, 9.0, 4.7], [0.35, 2.2, 1.8], 'vent');
MB('chamfer_top', 'chassis', [4.9, 11.3, 0.2], [1.0, 1.0, 11.4], 'hull', { rot: [0, 0, 45] });
MB('chamfer_low', 'chassis', [4.9, 6.8, 0.2], [1.0, 1.0, 11.0], 'hull2', { rot: [0, 0, 45] });
B('chamfer_front_low', 'chassis', [0, 6.6, -5.6], [8.0, 1.0, 1.0], 'hull2', { rot: [45, 0, 0] });
MB('bumper_fore', 'chassis', [4.95, 9.0, -5.95], [1.3, 4.3, 1.3], 'hull2', { rot: [0, 45, 0] });
MB('bumper_aft', 'chassis', [4.95, 9.0, 5.95], [1.3, 4.3, 1.3], 'hull2', { rot: [0, 45, 0] });
MB('deck_vent', 'chassis', [2.7, 12.0, -2.2], [2.0, 0.2, 2.6], 'vent');
B('status_bar', 'chassis', [0, 11.98, -4.4], [3.0, 0.15, 0.4], 'glow_amber');
// rear material pod
B('pod_body', 'chassis', [0, 9.4, 7.15], [7.0, 4.2, 2.5], 'hull2');
MB('pod_rail', 'chassis', [3.55, 9.4, 7.15], [0.5, 4.5, 2.7], 'dark');
B('pod_grille', 'chassis', [0, 8.2, 8.43], [5.0, 1.6, 0.1], 'grille');
MB('tail_light', 'chassis', [2.6, 10.6, 8.43], [1.0, 0.45, 0.1], 'glow_red');
B('pod_label', 'chassis', [0, 10.1, 8.43], [3.2, 0.8, 0.1], 'accent', { deco: 'text:MAT:#2b2f34' });
B('cargo_door', 'cargo_hatch', [0, 11.62, 7.1], [6.2, 0.3, 2.3], 'accent');
B('cargo_door_handle', 'cargo_hatch', [0, 11.82, 8.0], [2.0, 0.15, 0.3], 'metal');
MB('cargo_hinge', 'cargo_hatch', [2.4, 11.7, 6.0], [0.8, 0.35, 0.35], 'metal');

// ---- sensor turret
O('turret_ring', 'sensor_turret', [0, 12.45, -2.5], 1.8, 0.5, 'y', 'dark');
B('turret_base', 'sensor_turret', [0, 12.95, -2.5], [2.6, 0.7, 2.4], 'hull2');
B('head_housing', 'sensor_head', [0, 13.6, -2.6], [2.8, 1.5, 2.5], 'hull');
B('head_brow', 'sensor_head', [0, 14.45, -3.0], [2.6, 0.3, 1.6], 'accent');
O('head_bezel', 'sensor_head', [0, 13.55, -4.05], 0.78, 0.5, 'z', 'dark');
O('head_lens', 'sensor_iris', [0, 13.55, -4.36], 0.52, 0.2, 'z', 'lens');
MB('head_pod', 'sensor_head', [1.7, 13.55, -2.6], [0.6, 1.0, 1.7], 'accent2');
MB('head_pod_lens', 'sensor_head', [1.7, 13.55, -3.5], [0.4, 0.4, 0.1], 'glow_amber');
B('head_mast', 'sensor_head', [0.8, 14.75, -2.1], [0.2, 0.8, 0.2], 'chrome');

// ---- dock spine, antenna
O('spine_knob', 'dock_spine', [0, 12.7, 3.0], 1.0, 1.0, 'y', 'dark');
B('spine_cap', 'dock_spine', [0, 13.25, 3.0], [1.6, 0.22, 1.6], 'metal');
MB('spine_lug', 'dock_spine', [1.15, 12.7, 3.0], [0.4, 0.6, 0.8], 'hazard');
B('antenna_base', 'antenna', [3.0, 12.25, 4.2], [0.9, 0.5, 0.9], 'dark');
B('antenna_mast', 'antenna', [3.0, 13.35, 4.2], [0.25, 1.8, 0.25], 'chrome');
B('antenna_tip', 'antenna', [3.0, 14.35, 4.2], [0.45, 0.35, 0.45], 'glow_red');

// ---- belly arm-bay doors and landing skids
MB('hatch_door', 'hatch_{s}', [1.88, 5.32, -3.0], [3.65, 0.2, 3.4], 'hull2');
MB('hatch_hinge', 'hatch_{s}', [3.65, 5.32, -3.0], [0.3, 0.32, 3.0], 'metal');
MB('skid_strut_fore', 'skid_{s}', [3.95, 5.1, -0.6], [0.5, 1.9, 0.6], 'dark', { rot: [0, 0, -12] });
MB('skid_strut_aft', 'skid_{s}', [3.95, 5.1, 3.6], [0.5, 1.9, 0.6], 'dark', { rot: [0, 0, -12] });
MB('skid_rail', 'skid_{s}', [4.15, 4.15, 1.5], [0.8, 0.4, 5.6], 'metal');
MB('skid_pad_fore', 'skid_{s}', [4.15, 4.05, -1.4], [0.9, 0.3, 0.7], 'rubber');
MB('skid_pad_aft', 'skid_{s}', [4.15, 4.05, 4.4], [0.9, 0.3, 0.7], 'rubber');

// ---- four independent vectored thruster assemblies on fold-up booms
for (const fr of ['front', 'rear']) {
  const z = fr === 'front' ? -4.6 : 4.6, bb = 'boom_' + fr + '_{s}', tb = 'thruster_' + fr + '_{s}';
  MB(bb + '_arm', bb, [6.45, 9.6, z], [2.6, 1.1, 1.6], 'hull2');
  MB(bb + '_fairing', bb, [6.4, 10.25, z], [2.2, 0.3, 1.2], 'accent');
  MO(bb + '_joint', bb, [5.45, 9.6, z], 0.8, 0.6, 'x', 'dark');
  MO(tb + '_nacelle', tb, [8.3, 9.4, z], 1.6, 3.0, 'y', 'accent', { deco: 'stripe:#25292e:0.2' });
  MO(tb + '_gimbal', tb, [8.3, 9.6, z], 1.78, 0.45, 'y', 'dark');
  MO(tb + '_intake', tb, [8.3, 10.95, z], 1.3, 0.2, 'y', 'grille');
  MB(tb + '_hub', tb, [8.3, 11.08, z], [0.7, 0.12, 0.7], 'metal');
  MO(tb + '_nozzle', tb, [8.3, 7.6, z], 1.22, 0.7, 'y', 'dark');
  MB(tb + '_core', tb, [8.3, 7.22, z], [1.4, 0.08, 1.4], 'nozzle');
  MB(tb + '_vane', tb, [8.3, 7.1, z], [2.0, 0.12, 0.25], 'metal');
  MB(tb + '_plume', tb + '_flame', [8.3, 6.8, z], [1.0, 0.8, 1.0], 'glow_amber');
}

// ---- two 3-segment articulated arms with retractable tool heads
MO('arm_{s}_shoulder_hub', 'arm_{s}_shoulder', [3.4, 6.6, -4.8], 1.0, 1.4, 'x', 'dark');
MB('arm_{s}_shoulder_bracket', 'arm_{s}_shoulder', [3.4, 7.35, -4.8], [1.4, 1.0, 1.6], 'hull2');
MB('arm_{s}_upper_link', 'arm_{s}_upper', [3.4, 6.6, -7.0], [1.0, 1.0, 4.2], 'metal');
MB('arm_{s}_upper_armor', 'arm_{s}_upper', [3.4, 7.15, -7.0], [1.4, 0.35, 3.6], 'accent');
MB('arm_{s}_upper_plate_out', 'arm_{s}_upper', [4.02, 6.6, -7.0], [0.12, 1.2, 3.0], 'hull2');
MB('arm_{s}_upper_plate_in', 'arm_{s}_upper', [2.78, 6.6, -7.0], [0.12, 1.2, 3.0], 'hull2');
MB('arm_{s}_piston_rod', 'arm_{s}_upper', [3.4, 5.9, -7.3], [0.32, 0.32, 3.0], 'chrome');
MB('arm_{s}_piston_body', 'arm_{s}_upper', [3.4, 5.9, -5.9], [0.6, 0.6, 1.5], 'dark');
MO('arm_{s}_elbow', 'arm_{s}_fore', [3.4, 6.6, -9.2], 0.8, 1.5, 'x', 'dark');
MB('arm_{s}_fore_link', 'arm_{s}_fore', [3.4, 6.6, -11.0], [0.85, 0.85, 3.4], 'metal');
MB('arm_{s}_fore_armor', 'arm_{s}_fore', [3.4, 7.0, -11.0], [1.1, 0.3, 2.8], 'hull');
MB('arm_{s}_fore_line', 'arm_{s}_fore', [3.9, 6.3, -10.9], [0.15, 0.15, 3.0], 'rubber');
MO('arm_{s}_wrist_collar', 'arm_{s}_wrist', [3.4, 6.6, -13.1], 0.65, 0.9, 'z', 'dark');
MO('arm_{s}_wrist_ring', 'arm_{s}_wrist', [3.4, 6.6, -13.6], 0.75, 0.2, 'z', 'accent', { simple: true });
// right: welder + cutter tool changer
B('welder_head', 'arm_right_tool', [3.4, 6.6, -14.3], [1.4, 1.3, 1.2], 'hull2');
B('welder_head_band', 'arm_right_tool', [3.4, 7.3, -14.3], [1.45, 0.1, 1.0], 'hazard');
B('welder_collar', 'arm_right_welder', [3.4, 6.95, -15.05], [0.6, 0.6, 0.35], 'dark');
B('welder_barrel', 'arm_right_welder', [3.4, 6.95, -15.6], [0.4, 0.4, 1.1], 'chrome');
B('welder_tip', 'arm_right_tool_tip', [3.4, 6.95, -16.25], [0.26, 0.26, 0.2], 'glow_white');
O('cutter_disc', 'arm_right_cutter', [3.4, 6.15, -15.15], 0.72, 0.12, 'x', 'chrome', { simple: true });
B('cutter_hub', 'arm_right_cutter', [3.4, 6.15, -15.15], [0.22, 0.4, 0.4], 'dark');
B('cutter_guard', 'arm_right_tool', [3.4, 6.5, -14.95], [0.32, 0.14, 1.0], 'accent');
// left: gripper + diagnostic probe
B('gripper_head', 'arm_left_tool', [-3.4, 6.6, -14.2], [1.4, 1.2, 1.0], 'hull2');
B('gripper_sensor', 'arm_left_tool', [-4.15, 6.6, -14.2], [0.12, 0.6, 0.6], 'lens');
B('finger_upper', 'arm_left_finger_upper', [-3.4, 7.15, -15.4], [0.9, 0.25, 1.4], 'dark');
B('finger_upper_claw', 'arm_left_finger_upper', [-3.4, 6.95, -16.05], [0.9, 0.35, 0.25], 'metal');
B('finger_lower', 'arm_left_finger_lower', [-3.4, 6.05, -15.4], [0.9, 0.25, 1.4], 'dark');
B('finger_lower_claw', 'arm_left_finger_lower', [-3.4, 6.25, -16.05], [0.9, 0.35, 0.25], 'metal');
B('probe_rod', 'arm_left_probe', [-3.4, 6.6, -15.2], [0.2, 0.2, 1.0], 'chrome');
B('probe_emitter', 'arm_left_tool_tip', [-3.4, 6.6, -15.8], [0.3, 0.3, 0.12], 'glow_green');

Canvas.updateAll();
return { cubes: Cube.all.length, groups: Group.all.length };
