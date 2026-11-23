// LIGHT repair drone: compact rounded scout-maintenance pod, cyan Light-class livery.
VD.reset();
const B = VD.box, MB = VD.mbox, O = VD.oct, MO = VD.moct, G = VD.group, MG = VD.mgroup;
G('root', [0, 0, 0]);
G('body', [0, 8, 0], 'root');
G('chassis', [0, 8, 0], 'body');
G('sensor_head', [0, 8.1, -5.6], 'chassis');
G('sensor_iris', [0, 8.1, -6.4], 'sensor_head');
G('antenna', [1.6, 11.15, 2.2], 'chassis');
G('dock_latch', [0, 11.25, 0.5], 'chassis');
MG('hatch_{s}', [2.7, 4.75, -1], 'chassis');
MG('skid_{s}', [2.5, 5.1, 0.5], 'chassis');
MG('pylon_{s}', [4.2, 8.2, 0.5], 'chassis');
MG('thruster_{s}', [6.6, 8.2, 0.5], 'pylon_{s}');
MG('thruster_{s}_flame', [6.6, 6.45, 0.5], 'thruster_{s}');
G('booster', [0, 8.3, 5.3], 'chassis');
G('booster_flame', [0, 8.3, 7.05], 'booster');
MG('arm_{s}_shoulder', [2.0, 5.2, -2.6], 'chassis');
MG('arm_{s}_upper', [2.0, 5.2, -2.6], 'arm_{s}_shoulder');
MG('arm_{s}_fore', [2.0, 5.2, -6.0], 'arm_{s}_upper');
MG('arm_{s}_wrist', [2.0, 5.2, -8.8], 'arm_{s}_fore');
MG('arm_{s}_tool', [2.0, 5.2, -9.4], 'arm_{s}_wrist');
G('arm_right_tool_tip', [2.0, 5.2, -11.1], 'arm_right_tool');
G('arm_left_tool_tip', [-2.0, 5.2, -10.45], 'arm_left_tool');

// ---- hull: low, stepped, rounded pod
B('hull_core', 'chassis', [0, 8, 0], [8.5, 3.3, 9.5], 'hull');
B('hull_belt_lower', 'chassis', [0, 5.95, 0], [7.5, 1.0, 8.5], 'hull2');
B('hull_belly', 'chassis', [0, 5.2, 0], [6, 0.7, 7], 'vent');
B('hull_belt_upper', 'chassis', [0, 10.05, 0], [7.5, 1.0, 8.5], 'hull');
B('hull_crown', 'chassis', [0, 10.8, 0.2], [6, 0.7, 7], 'accent', { deco: 'pips:1:#e9fbff' });
B('hull_crown_spine', 'chassis', [0, 11.25, 0.2], [1.2, 0.3, 6.2], 'hull2');
B('hull_nose', 'chassis', [0, 8, -5.1], [6.5, 2.9, 1.0], 'hull');
B('hull_nose_chin', 'chassis', [0, 6.35, -4.85], [5.5, 0.9, 0.8], 'hull2', { rot: [-30, 0, 0] });
B('hull_tail', 'chassis', [0, 8.05, 5.05], [6.6, 3.0, 0.9], 'hull2');
B('hull_tail_cap', 'chassis', [0, 8.2, 5.65], [4.8, 2.3, 0.5], 'hull');
B('hull_tail_grille', 'chassis', [0, 6.85, 5.55], [4, 0.5, 0.1], 'grille');
B('crown_slope', 'chassis', [0, 10.3, 4.3], [5.6, 0.7, 1.8], 'hull', { rot: [28, 0, 0] });
MB('chamfer_top', 'chassis', [3.72, 10.5, 0.1], [0.95, 0.95, 7.6], 'hull', { rot: [0, 0, 45] });
MB('chamfer_core_top', 'chassis', [4.0, 9.55, 0.1], [0.8, 0.8, 8.8], 'hull2', { rot: [0, 0, 45] });
MB('chamfer_core_low', 'chassis', [4.0, 6.45, 0.1], [0.8, 0.8, 8.8], 'hull2', { rot: [0, 0, 45] });
MB('chamfer_low', 'chassis', [3.72, 5.45, 0.1], [0.9, 0.9, 7.0], 'hull2', { rot: [0, 0, 45] });
B('chamfer_nose_top', 'chassis', [0, 9.4, -4.95], [6.0, 0.8, 0.8], 'hull', { rot: [45, 0, 0] });
B('chamfer_front_top', 'chassis', [0, 10.5, -4.0], [6.6, 0.9, 0.9], 'hull', { rot: [45, 0, 0] });
B('chamfer_front_low', 'chassis', [0, 5.5, -4.0], [6.0, 0.9, 0.9], 'hull2', { rot: [45, 0, 0] });
MB('hull_corner_fore', 'chassis', [3.9, 8, -4.4], [1.15, 3.2, 1.15], 'hull2', { rot: [0, 45, 0] });
MB('hull_corner_aft', 'chassis', [3.9, 8, 4.4], [1.15, 3.2, 1.15], 'hull2', { rot: [0, 45, 0] });
MB('hull_cheek', 'chassis', [3.5, 9.75, -4.25], [1.3, 0.8, 1.3], 'accent', { rot: [0, 45, 0] });
MB('side_panel', 'chassis', [4.32, 8.0, 0.9], [0.2, 2.2, 4.6], 'accent2', { deco: 'text:L-1:#d9fbff' });
MB('side_light', 'chassis', [4.3, 6.9, -2.6], [0.14, 0.3, 2.4], 'glow');
MB('side_vent', 'chassis', [4.3, 9.2, -2.6], [0.14, 0.7, 2.2], 'vent');
B('nose_light', 'chassis', [0, 6.85, -5.65], [4.2, 0.3, 0.12], 'glow');
MB('crown_vent', 'chassis', [1.7, 11.22, 2.3], [1.4, 0.18, 2.2], 'vent');
MB('tail_lamp', 'chassis', [2.4, 9.0, 5.42], [0.8, 0.4, 0.1], 'glow_red');

// ---- optical eye
O('eye_bezel', 'sensor_head', [0, 8.1, -5.9], 1.95, 0.9, 'z', 'dark');
O('eye_ring', 'sensor_head', [0, 8.1, -6.33], 1.55, 0.3, 'z', 'metal');
O('eye_lens', 'sensor_iris', [0, 8.1, -6.5], 1.12, 0.22, 'z', 'lens');
B('eye_glint', 'sensor_iris', [-0.45, 8.55, -6.63], [0.3, 0.3, 0.05], 'glow_white');
B('eye_brow', 'chassis', [0, 9.95, -5.25], [5.4, 0.5, 1.1], 'dark', { rot: [-18, 0, 0] });

// ---- antenna and dock latch
B('antenna_base', 'antenna', [1.6, 11.4, 2.2], [0.8, 0.5, 0.8], 'dark');
B('antenna_mast', 'antenna', [1.6, 12.35, 2.2], [0.25, 1.6, 0.25], 'chrome');
B('antenna_tip', 'antenna', [1.6, 13.25, 2.2], [0.45, 0.35, 0.45], 'glow_red');
O('latch_knob', 'dock_latch', [0, 11.65, 0.5], 0.85, 0.9, 'y', 'dark');
B('latch_cap', 'dock_latch', [0, 12.15, 0.5], [1.3, 0.2, 1.3], 'metal');
MB('latch_lug', 'dock_latch', [0.95, 11.65, 0.5], [0.35, 0.5, 0.7], 'hazard');

// ---- belly tool hatches and fold skids
MB('hatch_door', 'hatch_{s}', [1.38, 4.72, -1], [2.65, 0.2, 3.8], 'hull2');
MB('hatch_hinge', 'hatch_{s}', [2.65, 4.72, -1], [0.25, 0.3, 3.4], 'metal');
MB('skid_strut_fore', 'skid_{s}', [2.85, 4.35, -0.9], [0.45, 1.6, 0.5], 'dark', { rot: [0, 0, -12] });
MB('skid_strut_aft', 'skid_{s}', [2.85, 4.35, 1.9], [0.45, 1.6, 0.5], 'dark', { rot: [0, 0, -12] });
MB('skid_rail', 'skid_{s}', [3.05, 3.5, 0.5], [0.7, 0.35, 4.0], 'metal');
MB('skid_pad_fore', 'skid_{s}', [3.05, 3.4, -1.65], [0.8, 0.3, 0.6], 'rubber');
MB('skid_pad_aft', 'skid_{s}', [3.05, 3.4, 2.65], [0.8, 0.3, 0.6], 'rubber');

// ---- pylons and vectored thruster nacelles
MB('pylon_strut', 'pylon_{s}', [5.05, 8.2, 0.5], [1.9, 0.9, 1.8], 'hull2');
MB('pylon_fairing', 'pylon_{s}', [5.0, 8.75, 0.5], [1.6, 0.3, 1.3], 'accent');
MO('pylon_joint', 'pylon_{s}', [4.45, 8.2, 0.5], 0.75, 0.5, 'x', 'dark');
MO('thruster_{s}_nacelle', 'thruster_{s}', [6.6, 8.2, 0.5], 1.7, 2.6, 'y', 'hull', { deco: 'stripe:#1fb7c9:0.22' });
MO('thruster_{s}_intake', 'thruster_{s}', [6.6, 9.55, 0.5], 1.35, 0.2, 'y', 'grille');
MO('thruster_{s}_nozzle', 'thruster_{s}', [6.6, 6.75, 0.5], 1.3, 0.5, 'y', 'dark');
MB('thruster_{s}_core', 'thruster_{s}', [6.6, 6.47, 0.5], [1.5, 0.08, 1.5], 'nozzle');
MB('thruster_{s}_hub', 'thruster_{s}', [6.6, 9.68, 0.5], [0.7, 0.12, 0.7], 'metal');
MB('thruster_{s}_vane', 'thruster_{s}', [6.6, 6.35, 0.5], [2.2, 0.12, 0.25], 'metal');
MB('thruster_{s}_plume', 'thruster_{s}_flame', [6.6, 6.0, 0.5], [1.0, 0.7, 1.0], 'glow');

// ---- rear booster
O('booster_housing', 'booster', [0, 8.3, 5.95], 1.3, 1.5, 'z', 'metal');
O('booster_nozzle', 'booster', [0, 8.3, 6.8], 1.05, 0.3, 'z', 'dark');
B('booster_core', 'booster', [0, 8.3, 6.97], [1.3, 1.3, 0.05], 'nozzle');
B('booster_plume', 'booster_flame', [0, 8.3, 7.35], [0.8, 0.8, 0.6], 'glow');

// ---- articulated arms (right: micro welder, left: diagnostic scanner)
MO('arm_{s}_shoulder_hub', 'arm_{s}_shoulder', [2.0, 5.2, -2.6], 0.75, 1.2, 'x', 'dark');
MB('arm_{s}_shoulder_bracket', 'arm_{s}_shoulder', [2.0, 5.75, -2.6], [1.0, 0.8, 1.2], 'hull2');
MB('arm_{s}_upper_link', 'arm_{s}_upper', [2.0, 5.2, -4.3], [0.7, 0.7, 3.2], 'metal');
MB('arm_{s}_upper_cover', 'arm_{s}_upper', [2.0, 5.6, -4.3], [1.0, 0.25, 2.6], 'hull');
MB('arm_{s}_upper_piston', 'arm_{s}_upper', [2.0, 4.75, -4.2], [0.3, 0.3, 2.4], 'chrome');
MO('arm_{s}_elbow', 'arm_{s}_fore', [2.0, 5.2, -6.0], 0.6, 1.1, 'x', 'dark');
MB('arm_{s}_fore_link', 'arm_{s}_fore', [2.0, 5.2, -7.4], [0.6, 0.6, 2.6], 'metal');
MB('arm_{s}_fore_cover', 'arm_{s}_fore', [2.0, 5.47, -7.4], [0.8, 0.2, 2.0], 'accent');
MO('arm_{s}_wrist_collar', 'arm_{s}_wrist', [2.0, 5.2, -9.0], 0.5, 0.8, 'z', 'dark');
B('welder_body', 'arm_right_tool', [2.0, 5.2, -9.9], [0.8, 0.8, 1.0], 'hull2');
B('welder_shield', 'arm_right_tool', [2.0, 5.65, -10.1], [0.9, 0.12, 0.9], 'hazard');
B('welder_nozzle', 'arm_right_tool', [2.0, 5.2, -10.75], [0.35, 0.35, 0.8], 'chrome');
B('welder_tip', 'arm_right_tool_tip', [2.0, 5.2, -11.2], [0.24, 0.24, 0.16], 'glow_white');
B('scanner_head', 'arm_left_tool', [-2.0, 5.2, -9.85], [1.0, 0.7, 0.9], 'dark');
B('scanner_emitter', 'arm_left_tool_tip', [-2.0, 5.2, -10.33], [0.7, 0.42, 0.1], 'lens');
B('scanner_prong_a', 'arm_left_tool', [-2.45, 5.2, -10.55], [0.12, 0.3, 0.7], 'metal');
B('scanner_prong_b', 'arm_left_tool', [-1.55, 5.2, -10.55], [0.12, 0.3, 0.7], 'metal');

Canvas.updateAll();
return { cubes: Cube.all.length, groups: Group.all.length };
