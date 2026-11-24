// CAPITAL repair drone: heavy industrial capital-ship maintenance robot. Own silhouette (broad armoured
// gunmetal hull, crimson armour, gold trim), four heavy arms, four fold-up vectored nacelles + twin main engines.
VD.reset();
const B = VD.box, MB = VD.mbox, O = VD.oct, MO = VD.moct, G = VD.group, MG = VD.mgroup;
G('root', [0, 0, 0]);
G('body', [0, 16, 0], 'root');
G('chassis', [0, 16, 0], 'body');
G('sensor_turret', [0, 23.3, -5], 'chassis');
G('sensor_head', [0, 25.3, -5.2], 'sensor_turret');
G('sensor_iris', [0, 25.3, -7.9], 'sensor_head');
G('sensor_array', [0, 23.6, 2.5], 'chassis');
G('dock_spine', [0, 23.6, 7.5], 'chassis');
G('antenna', [7.5, 23.4, 11], 'chassis');
MG('hatch_{s}', [9.2, 9.15, -5.5], 'chassis');
MG('skid_{s}', [8.5, 9.3, 3], 'chassis');
for (const fr of ['front', 'rear']) {
  const z = fr === 'front' ? -8.5 : 8.5;
  MG('boom_' + fr + '_{s}', [11.2, 16, z], 'chassis');
  MG('thruster_' + fr + '_{s}', [19.5, 15.5, z], 'boom_' + fr + '_{s}');
  MG('thruster_' + fr + '_{s}_flame', [19.5, 10.95, z], 'thruster_' + fr + '_{s}');
}
G('main_engines', [0, 15.5, 16.4], 'chassis');
G('main_engines_flame', [0, 15.5, 19.6], 'main_engines');
// heavy lower arms (right: heavy welder, left: heavy gripper / manipulator)
MG('arm_{s}_shoulder', [7.5, 10.5, -14.5], 'chassis');
MG('arm_{s}_upper', [7.5, 10.5, -14.5], 'arm_{s}_shoulder');
MG('arm_{s}_fore', [7.5, 10.5, -22.5], 'arm_{s}_upper');
MG('arm_{s}_wrist', [7.5, 10.5, -30], 'arm_{s}_fore');
MG('arm_{s}_tool', [7.5, 10.5, -31.2], 'arm_{s}_wrist');
G('arm_right_welder', [7.5, 11, -33.2], 'arm_right_tool');
G('arm_right_tool_tip', [7.5, 11, -35.6], 'arm_right_welder');
G('arm_left_finger_upper', [-7.5, 11.7, -33.0], 'arm_left_tool');
G('arm_left_finger_lower', [-7.5, 9.3, -33.0], 'arm_left_tool');
G('arm_left_thumb', [-9.0, 10.5, -33.0], 'arm_left_tool');
G('arm_left_tool_tip', [-7.5, 10.5, -33.3], 'arm_left_tool');
// upper auxiliary arms (right: plasma cutter, left: advanced diagnostic array)
MG('arm_aux_{s}_shoulder', [9, 20, -15], 'chassis');
MG('arm_aux_{s}_upper', [9, 20, -15], 'arm_aux_{s}_shoulder');
MG('arm_aux_{s}_fore', [9, 20, -21], 'arm_aux_{s}_upper');
MG('arm_aux_{s}_wrist', [9, 20, -26.2], 'arm_aux_{s}_fore');
MG('arm_aux_{s}_tool', [9, 20, -27.0], 'arm_aux_{s}_wrist');
G('arm_aux_right_coil', [9, 20, -29.0], 'arm_aux_right_tool');
G('arm_aux_right_tool_tip', [9, 20, -30.3], 'arm_aux_right_tool');
G('arm_aux_left_array', [-9, 20.7, -28.3], 'arm_aux_left_tool');
G('arm_aux_left_tool_tip', [-9, 20, -28.9], 'arm_aux_left_array');

// ---- reinforced armoured hull
B('hull_core', 'chassis', [0, 16, 0], [22, 11, 28], 'hull');
B('hull_belly', 'chassis', [0, 10.2, -0.5], [19, 1.8, 25], 'hull2');
B('hull_keel', 'chassis', [0, 8.9, 7], [12, 1.2, 10], 'vent');
B('hull_deck', 'chassis', [0, 22, 0.5], [19, 1.8, 25], 'hull');
B('hull_crown', 'chassis', [0, 23.2, 0.5], [12, 0.8, 15], 'accent', { deco: 'pips:3:#f3d27a' });
B('crown_ridge', 'chassis', [0, 23.7, 0.5], [2.4, 0.4, 13], 'hull2');
B('hull_nose', 'chassis', [0, 16, -14.7], [18, 9, 1.4], 'hull');
B('hull_glacis', 'chassis', [0, 21.3, -13], [18, 1.4, 4.5], 'hull2', { rot: [-35, 0, 0] });
B('hull_chin', 'chassis', [0, 10.9, -13.8], [16, 1.5, 2.4], 'hull2', { rot: [35, 0, 0] });
B('visor_band', 'chassis', [0, 17.8, -15.6], [12, 3.4, 0.4], 'dark');
O('visor_lens', 'chassis', [0, 17.8, -15.95], 1.3, 0.4, 'z', 'lens');
MB('visor_side_lens', 'chassis', [3.6, 17.8, -15.85], [2.4, 1.2, 0.2], 'lens');
B('visor_grille', 'chassis', [0, 16.4, -15.85], [9, 0.5, 0.12], 'grille');
MB('headlight', 'chassis', [3.6, 14.4, -15.55], [3.0, 1.0, 0.3], 'glow_white');
MB('headlight_hood', 'chassis', [3.6, 15.05, -15.65], [3.4, 0.3, 0.6], 'dark');
B('nose_hazard', 'chassis', [0, 12.4, -15.55], [8, 0.8, 0.3], 'hazard');
MB('nose_rib', 'chassis', [7.6, 16.5, -15.55], [0.9, 5, 0.4], 'accent');
B('nose_lip', 'chassis', [0, 20.9, -15.4], [14, 0.4, 0.4], 'gold');
MB('lower_shoulder_housing', 'chassis', [7.5, 12.3, -14.9], [4, 2.4, 2.2], 'hull2');
MB('aux_shoulder_housing', 'chassis', [9, 20.6, -14.6], [2.6, 2.6, 1.6], 'accent');
MB('side_armor', 'chassis', [11.6, 16.5, -1], [1.2, 7, 16], 'accent', { deco: 'text:C-3:#f3d27a' });
MB('side_armor_trim', 'chassis', [11.7, 20.4, -1], [1.0, 0.5, 15], 'gold');
MB('side_armor_bolt_fore', 'chassis', [12.3, 16.5, -8.2], [0.4, 5, 0.8], 'metal');
MB('side_armor_bolt_aft', 'chassis', [12.3, 16.5, 6.2], [0.4, 5, 0.8], 'metal');
MB('side_skirt', 'chassis', [11.35, 11.9, 0], [0.9, 2.4, 26], 'dark');
MB('side_vent', 'chassis', [11.55, 15, 10.5], [0.9, 4, 4.5], 'vent');
MB('chamfer_top', 'chassis', [10.8, 21.4, 0], [2.2, 2.2, 25], 'hull', { rot: [0, 0, 45] });
MB('chamfer_low', 'chassis', [10.8, 10.7, 0], [2.0, 2.0, 24], 'hull2', { rot: [0, 0, 45] });
MB('bumper_fore', 'chassis', [10.8, 16, -13.6], [2.6, 10, 2.6], 'hull2', { rot: [0, 45, 0] });
MB('bumper_aft', 'chassis', [10.8, 16, 13.6], [2.6, 10, 2.6], 'hull2', { rot: [0, 45, 0] });
MB('deck_vent', 'chassis', [6.5, 23.0, -2], [3, 0.2, 4], 'vent');
B('grade_plate', 'chassis', [0, 23.0, -10.4], [7, 0.2, 2.6], 'gold', { deco: 'text:C-3:#1d2025:up' });
for (let i = 0; i < 3; i++) B('grade_pip_' + (i + 1), 'chassis', [-2.2 + i * 2.2, 23.05, -12.4], [1.2, 0.3, 1.0], 'glow_gold');
B('status_bar', 'chassis', [0, 23.65, -6.9], [3.0, 0.15, 0.4], 'glow_gold');
// rear engine block + radiators
B('engine_housing', 'chassis', [0, 15.5, 15.2], [16, 8, 2.4], 'hull2');
B('rear_grille', 'chassis', [0, 12.4, 16.45], [10, 1.4, 0.2], 'grille');
MB('tail_light', 'chassis', [6.8, 18.8, 16.45], [1.6, 0.6, 0.15], 'glow_red');
B('rear_label', 'chassis', [0, 18.8, 16.45], [4.4, 1.2, 0.15], 'accent', { deco: 'text:C-3:#f3d27a' });
for (let i = -2; i <= 2; i++) B('radiator_fin_' + (i + 2), 'chassis', [i * 2.2, 23.6, 12], [0.4, 1.4, 3], 'metal');

// ---- advanced sensor array: turret head + rotating phased-array mast
O('turret_ring', 'sensor_turret', [0, 23.3, -5], 3.0, 0.8, 'y', 'dark', { dl: 0.1 });
B('turret_base', 'sensor_turret', [0, 24.1, -5], [4.4, 1, 4], 'hull2');
B('head_housing', 'sensor_head', [0, 25.4, -5.2], [5, 2.4, 4.2], 'hull');
B('head_brow', 'sensor_head', [0, 26.75, -5.8], [4.6, 0.4, 2.6], 'accent');
O('head_bezel', 'sensor_head', [0, 25.3, -7.5], 1.25, 0.6, 'z', 'dark');
O('head_lens', 'sensor_iris', [0, 25.3, -7.9], 0.85, 0.25, 'z', 'lens');
MB('head_pod', 'sensor_head', [3.0, 25.3, -5.2], [1.0, 1.8, 3.0], 'accent2');
MB('head_pod_lens', 'sensor_head', [3.0, 25.3, -6.75], [0.6, 0.6, 0.12], 'glow_blue');
B('head_mast', 'sensor_head', [1.4, 27.3, -4.6], [0.3, 1.5, 0.3], 'chrome');
O('array_mast', 'sensor_array', [0, 24.6, 2.5], 0.6, 2.0, 'y', 'dark');
B('array_panel', 'sensor_array', [0, 26.6, 2.5], [5, 2.6, 0.4], 'grille');
B('array_frame', 'sensor_array', [0, 28.0, 2.5], [5.4, 0.3, 0.6], 'gold');
MB('array_wing', 'sensor_array', [3.1, 26.6, 2.7], [1.4, 2.0, 0.3], 'metal', { rot: [0, -20, 0] });
B('array_emitter', 'sensor_array', [0, 26.6, 2.25], [1.2, 1.2, 0.12], 'glow_blue');

// ---- dock spine, antenna
O('spine_knob', 'dock_spine', [0, 24.4, 7.5], 1.6, 1.6, 'y', 'dark');
B('spine_cap', 'dock_spine', [0, 25.35, 7.5], [2.6, 0.35, 2.6], 'metal');
MB('spine_lug', 'dock_spine', [1.9, 24.4, 7.5], [0.6, 0.9, 1.2], 'hazard');
B('antenna_base', 'antenna', [7.5, 23.15, 11], [1.2, 0.6, 1.2], 'dark');
B('antenna_mast', 'antenna', [7.5, 24.9, 11], [0.35, 3, 0.35], 'chrome');
B('antenna_tip', 'antenna', [7.5, 26.55, 11], [0.6, 0.5, 0.6], 'glow_red');

// ---- belly tool-bay doors and heavy landing skids
MB('hatch_door', 'hatch_{s}', [4.6, 9.15, -5.5], [9.1, 0.3, 9], 'hull2');
MB('hatch_hinge', 'hatch_{s}', [9.1, 9.1, -5.5], [0.4, 0.45, 8.4], 'metal');
MB('skid_strut_fore', 'skid_{s}', [9.3, 7.8, -1.5], [1.0, 3.0, 1.2], 'dark', { rot: [0, 0, -12] });
MB('skid_strut_aft', 'skid_{s}', [9.3, 7.8, 8.0], [1.0, 3.0, 1.2], 'dark', { rot: [0, 0, -12] });
MB('skid_hydraulic', 'skid_{s}', [9.0, 7.6, 3.2], [0.45, 0.45, 9.4], 'chrome');
MB('skid_rail', 'skid_{s}', [9.8, 6.2, 3.2], [1.5, 0.8, 14], 'metal');
MB('skid_pad_fore', 'skid_{s}', [9.8, 5.7, -3.2], [1.8, 0.4, 1.6], 'rubber');
MB('skid_pad_aft', 'skid_{s}', [9.8, 5.7, 9.6], [1.8, 0.4, 1.6], 'rubber');

// ---- four heavy vectored nacelles on fold-up booms
for (const fr of ['front', 'rear']) {
  const z = fr === 'front' ? -8.5 : 8.5, bb = 'boom_' + fr + '_{s}', tb = 'thruster_' + fr + '_{s}';
  MB(bb + '_arm', bb, [15.2, 16, z], [7, 2.4, 3.2], 'hull2');
  MB(bb + '_fairing', bb, [14.8, 17.45, z], [5.6, 0.5, 2.4], 'accent');
  MB(bb + '_brace', bb, [15.0, 14.6, z], [5, 0.6, 1.2], 'metal');
  MO(bb + '_joint', bb, [11.6, 16, z], 1.6, 1.4, 'x', 'dark');
  MO(tb + '_nacelle', tb, [19.5, 15.5, z], 3.0, 6.0, 'y', 'hull', { deco: 'stripe:#d1a03a:0.12' });
  MO(tb + '_collar', tb, [19.5, 17.2, z], 3.35, 1.2, 'y', 'accent');
  MO(tb + '_gimbal', tb, [19.5, 13.6, z], 3.3, 0.8, 'y', 'dark');
  MO(tb + '_intake', tb, [19.5, 18.6, z], 2.6, 0.3, 'y', 'grille');
  MB(tb + '_hub', tb, [19.5, 18.8, z], [1.4, 0.2, 1.4], 'metal');
  MB(tb + '_shield', tb, [22.9, 15.5, z], [0.5, 4.5, 3.2], 'accent2');
  MO(tb + '_nozzle', tb, [19.5, 11.9, z], 2.4, 1.6, 'y', 'dark');
  MB(tb + '_core', tb, [19.5, 11.05, z], [2.8, 0.12, 2.8], 'nozzle');
  MB(tb + '_vane', tb, [19.5, 10.95, z], [4.0, 0.2, 0.45], 'metal');
  MB(tb + '_vane_cross', tb, [19.5, 10.93, z], [0.45, 0.2, 4.0], 'metal');
  MB(tb + '_plume', tb + '_flame', [19.5, 10.1, z], [2.2, 1.7, 2.2], 'glow_flame');
}
// twin main engines
B('engine_mount', 'main_engines', [0, 15.5, 16.9], [5, 3, 1], 'dark');
MO('engine_bell', 'main_engines', [5, 15.5, 17.8], 2.3, 2.8, 'z', 'metal');
MO('engine_ring', 'main_engines', [5, 15.5, 19.35], 2.0, 0.4, 'z', 'dark');
MB('engine_core', 'main_engines', [5, 15.5, 19.56], [2.8, 2.8, 0.08], 'nozzle');
MB('engine_plume', 'main_engines_flame', [5, 15.5, 20.3], [2.0, 2.0, 1.4], 'glow_flame');

// ---- heavy lower arms
MO('arm_{s}_shoulder_hub', 'arm_{s}_shoulder', [7.5, 10.5, -14.5], 2.0, 2.6, 'x', 'dark');
MB('arm_{s}_shoulder_bracket', 'arm_{s}_shoulder', [7.5, 12.1, -14.5], [2.6, 1.6, 2.8], 'hull2');
MB('arm_{s}_upper_link', 'arm_{s}_upper', [7.5, 10.5, -18.5], [1.8, 1.8, 7.6], 'metal');
MB('arm_{s}_upper_armor', 'arm_{s}_upper', [7.5, 11.6, -18.6], [2.6, 0.6, 6.4], 'accent');
MB('arm_{s}_upper_plate_out', 'arm_{s}_upper', [8.75, 10.5, -18.5], [0.2, 2.2, 5.6], 'hull2');
MB('arm_{s}_upper_plate_in', 'arm_{s}_upper', [6.25, 10.5, -18.5], [0.2, 2.2, 5.6], 'hull2');
MB('arm_{s}_piston_rod', 'arm_{s}_upper', [7.5, 9.2, -19.4], [0.6, 0.6, 5.6], 'chrome');
MB('arm_{s}_piston_body', 'arm_{s}_upper', [7.5, 9.2, -16.6], [1.0, 1.0, 2.4], 'dark');
MO('arm_{s}_elbow', 'arm_{s}_fore', [7.5, 10.5, -22.5], 1.5, 2.6, 'x', 'dark');
MB('arm_{s}_fore_link', 'arm_{s}_fore', [7.5, 10.5, -26.3], [1.5, 1.5, 7.0], 'metal');
MB('arm_{s}_fore_armor', 'arm_{s}_fore', [7.5, 11.4, -26.3], [2.1, 0.5, 5.6], 'hull');
MB('arm_{s}_fore_band', 'arm_{s}_fore', [7.5, 10.5, -28.6], [1.8, 1.8, 0.5], 'gold');
MB('arm_{s}_fore_line', 'arm_{s}_fore', [8.4, 9.8, -26.2], [0.3, 0.3, 6.0], 'rubber');
MO('arm_{s}_wrist_collar', 'arm_{s}_wrist', [7.5, 10.5, -30.6], 1.2, 1.6, 'z', 'dark');
MO('arm_{s}_wrist_ring', 'arm_{s}_wrist', [7.5, 10.5, -31.3], 1.4, 0.4, 'z', 'accent', { simple: true });
// right: heavy welder
B('welder_head', 'arm_right_tool', [7.5, 10.5, -32.4], [2.6, 2.4, 2.0], 'hull2');
B('welder_head_band', 'arm_right_tool', [7.5, 11.75, -32.4], [2.65, 0.2, 1.8], 'hazard');
for (const dx of [-1.45, 1.45]) B('welder_heatsink_' + (dx > 0 ? 'out' : 'in'), 'arm_right_tool', [7.5 + dx, 10.3, -32.4], [0.3, 1.8, 1.6], 'metal');
B('welder_collar', 'arm_right_welder', [7.5, 11, -33.6], [1.1, 1.1, 0.6], 'dark');
B('welder_barrel', 'arm_right_welder', [7.5, 11, -34.6], [0.75, 0.75, 2.0], 'chrome');
B('welder_tip', 'arm_right_tool_tip', [7.5, 11, -35.75], [0.5, 0.5, 0.3], 'glow_white');
// left: heavy three-claw gripper with manipulator sensor
B('gripper_head', 'arm_left_tool', [-7.5, 10.5, -32.3], [2.6, 2.4, 1.8], 'hull2');
B('gripper_band', 'arm_left_tool', [-7.5, 10.5, -31.5], [2.7, 2.5, 0.3], 'gold');
B('finger_upper', 'arm_left_finger_upper', [-7.5, 12.0, -34.5], [2.0, 0.5, 2.8], 'dark');
B('finger_upper_claw', 'arm_left_finger_upper', [-7.5, 11.5, -35.8], [2.0, 0.8, 0.5], 'metal');
B('finger_lower', 'arm_left_finger_lower', [-7.5, 9.0, -34.5], [2.0, 0.5, 2.8], 'dark');
B('finger_lower_claw', 'arm_left_finger_lower', [-7.5, 9.5, -35.8], [2.0, 0.8, 0.5], 'metal');
B('thumb', 'arm_left_thumb', [-9.3, 10.5, -34.3], [0.5, 1.2, 2.4], 'dark');
B('thumb_claw', 'arm_left_thumb', [-8.9, 10.5, -35.4], [0.7, 1.2, 0.4], 'metal');
B('gripper_sensor', 'arm_left_tool_tip', [-7.5, 10.5, -33.3], [0.6, 0.6, 0.2], 'lens');

// ---- auxiliary upper arms
MO('arm_aux_{s}_shoulder_hub', 'arm_aux_{s}_shoulder', [9, 20, -15], 1.3, 1.8, 'x', 'dark');
MB('arm_aux_{s}_upper_link', 'arm_aux_{s}_upper', [9, 20, -18], [1.2, 1.2, 6], 'metal');
MB('arm_aux_{s}_upper_armor', 'arm_aux_{s}_upper', [9, 20.8, -18], [1.7, 0.4, 5], 'accent');
MB('arm_aux_{s}_piston', 'arm_aux_{s}_upper', [9, 19.2, -18], [0.4, 0.4, 4.4], 'chrome');
MO('arm_aux_{s}_elbow', 'arm_aux_{s}_fore', [9, 20, -21], 1.0, 1.8, 'x', 'dark');
MB('arm_aux_{s}_fore_link', 'arm_aux_{s}_fore', [9, 20, -23.6], [1.0, 1.0, 5], 'metal');
MB('arm_aux_{s}_fore_armor', 'arm_aux_{s}_fore', [9, 20.65, -23.6], [1.4, 0.35, 4], 'hull');
MO('arm_aux_{s}_wrist_collar', 'arm_aux_{s}_wrist', [9, 20, -26.6], 0.8, 1.1, 'z', 'dark');
// aux right: plasma cutter
B('cutter_body', 'arm_aux_right_tool', [9, 20, -27.9], [1.6, 1.6, 1.6], 'hull2');
B('cutter_barrel', 'arm_aux_right_tool', [9, 20, -29.4], [0.7, 0.7, 1.6], 'chrome');
O('cutter_coil', 'arm_aux_right_coil', [9, 20, -29.0], 0.6, 0.3, 'z', 'gold', { simple: true });
B('cutter_tip', 'arm_aux_right_tool_tip', [9, 20, -30.35], [0.45, 0.45, 0.25], 'glow_blue');
// aux left: advanced diagnostic array
B('diag_body', 'arm_aux_left_tool', [-9, 20, -27.8], [1.8, 1.4, 1.4], 'dark');
B('diag_antenna', 'arm_aux_left_tool', [-9, 21.0, -28.0], [0.15, 0.8, 0.15], 'chrome');
B('diag_panel', 'arm_aux_left_array', [-9, 20.2, -28.6], [1.8, 1.2, 0.2], 'dark');
B('diag_emitter', 'arm_aux_left_tool_tip', [-9, 20.2, -28.75], [1.4, 0.9, 0.12], 'lens');
for (const dx of [-0.9, 0.9]) B('diag_prong_' + (dx > 0 ? 'in' : 'out'), 'arm_aux_left_array', [-9 + dx, 20.2, -29.1], [0.15, 0.4, 1.0], 'metal');

Canvas.updateAll();
return { cubes: Cube.all.length, groups: Group.all.length };
