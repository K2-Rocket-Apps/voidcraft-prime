package dev.voidcraft.adapter.fabric.client.bridge;

/** Bridge demo material swatches, keyed by registry id. No ship geometry or loadout is stored here. */
final class TacticalPigment {
    private static final int[] RGB = {
            0x636a73, 0x080a0f, 0x1c2026, 0x272f35, 0x2a3137, 0x2a3239, 0x2ad05d, 0x2b3d43, 0x2c333a,
            0x2d3334, 0x2d343b, 0x2e353d, 0x2e373e, 0x2f363a, 0x2f3c44, 0x30383c, 0x30393e, 0x31383c,
            0x323939, 0x323b41, 0x323d42, 0x32454d, 0x334cb2, 0x342c4c, 0x343c42, 0x343e42, 0x34464c,
            0x35399d, 0x353d3f, 0x354146, 0x363d42, 0x364146, 0x373d4b, 0x374046, 0x384044, 0x38444a,
            0x3a4045, 0x3a535a, 0x3c454c, 0x3c474f, 0x3c555c, 0x3d403d, 0x3e484f, 0x3e5365, 0x404c54,
            0x414448, 0x424850, 0x434555, 0x454653, 0x464751, 0x47475c, 0x474a58, 0x48484f, 0x484954,
            0x493a42, 0x494955, 0x494957, 0x4a515a, 0x4b4c5b, 0x4c5664, 0x4d4e5d, 0x4d5364, 0x50515e,
            0x505160, 0x50595e, 0x515160, 0x515362, 0x515363, 0x52515e, 0x52535f, 0x525464, 0x525656,
            0x536271, 0x545867, 0x556079, 0x57524e, 0x584f47, 0x58564a, 0x586675, 0x596d2d, 0x5a7695,
            0x5d594e, 0x5e5c53, 0x5f4e3a, 0x5f6e69, 0x5f8aa6, 0x606c72, 0x636e75, 0x646b74, 0x65573e,
            0x655a49, 0x665741, 0x667f33, 0x6699d8, 0x6c5635, 0x6f9a45, 0x6fa8ff, 0x6fd0ff, 0x706d6a,
            0x725430, 0x7a7a7a, 0x7c603a, 0x7d7d7d, 0x7f6536, 0x7fc4ff, 0x848685, 0x859aa4, 0x86643b,
            0x888b88, 0x8a8a8a, 0x8f6f34, 0x909093, 0x9294a2, 0x9e9e9e, 0x9fafbb, 0x9fb8b8, 0xa0b4bb,
            0xb02e26, 0xb1b1aa, 0xb5bbc3, 0xcfd5d6, 0xcfe6ee, 0xd8ece6, 0xdcdcdc, 0xe5f4e4, 0xe8ecef,
            0xe9ecec, 0xece6df, 0xf09347, 0xf0af15, 0xff8f4a, 0xffb27a, 0xffe2a0, 0xfff1cf
    };
    static final int COUNT = RGB.length;

    private TacticalPigment() {
    }

    static double light(int rgb) {
        return .8 + .4 * ((rgb >> 16) * .30 + (rgb >> 8 & 255) * .55 + (rgb & 255) * .15) / 255;
    }

    static double brightness(int pigment) {
        return light(RGB[pigment]);
    }

    static int swatch(int pigment) {
        return RGB[pigment];
    }

    static int rgb(String namespace, String path) {
        return RGB[index(namespace, path)];
    }

    static int index(String namespace, String path) {
        if (namespace.equals("minecraft")) {
            return switch (path) {
                case "black_concrete" -> 1;
                case "emerald_block" -> 6;
                case "blue_stained_glass" -> 22;
                case "blue_wool" -> 27;
                case "moss_block" -> 79;
                case "green_stained_glass" -> 92;
                case "light_blue_stained_glass" -> 93;
                case "grass_block" -> 95;
                case "spruce_slab", "spruce_stairs" -> 99;
                case "dispenser" -> 100;
                case "ladder" -> 101;
                case "stone" -> 102;
                case "polished_andesite", "polished_andesite_slab" -> 105;
                case "barrel" -> 107;
                case "iron_bars" -> 108;
                case "smooth_stone", "smooth_stone_slab" -> 113;
                case "red_stained_glass" -> 117;
                case "white_concrete" -> 120;
                case "glass" -> 121;
                case "sea_lantern" -> 122;
                case "iron_block" -> 123;
                case "verdant_froglight" -> 124;
                case "white_carpet", "white_wool" -> 126;
                case "smooth_quartz" -> 127;
                case "shroomlight" -> 128;
                case "yellow_concrete" -> 129;
                default -> 109;
            };
        }
        if (namespace.equals("voidcraft")) {
            return switch (path) {
                case "ablative_plate", "airlock_controller", "blast_door", "bulkhead_plating",
                        "drone_bay_controller", "drone_bay_leaf", "hull_plate", "hull_plating",
                        "hull_slope", "hull_slope_inverted", "pressure_door", "reactive_plate",
                        "spall_liner", "wall_panel" -> 0;
                case "hull_marking" -> 2;
                case "transporter_emitter" -> 3;
                case "automation_console" -> 4;
                case "computer_station" -> 5;
                case "strategic_armor" -> 7;
                case "pattern_buffer" -> 8;
                case "phaser_array_strategic" -> 9;
                case "computer_core" -> 10;
                case "grate" -> 11;
                case "pattern_buffer_capital" -> 12;
                case "power_storage_strategic" -> 13;
                case "life_support_unit_strategic" -> 14;
                case "launcher_mount_strategic" -> 15;
                case "flak_cannon_strategic" -> 16;
                case "power_conduit_strategic" -> 17;
                case "spinal_mount_strategic" -> 18;
                case "gravity_generator_strategic" -> 19;
                case "nullstar_launcher_strategic" -> 20;
                case "holo_projector_capital" -> 21;
                case "cloaking_device" -> 23;
                case "search_array_strategic" -> 24;
                case "tractor_emitter_strategic" -> 25;
                case "transporter_core_strategic" -> 26;
                case "decoy_launcher_strategic" -> 28;
                case "beam_mount_strategic" -> 29;
                case "jammer_array_strategic" -> 30;
                case "shield_emitter_strategic" -> 31;
                case "cloaking_device_strategic" -> 32;
                case "survey_array_strategic" -> 33;
                case "pointdefense_mount_strategic" -> 34;
                case "pattern_buffer_strategic" -> 35;
                case "launcher_magazine_strategic" -> 36;
                case "transporter_inhibitor_strategic" -> 37;
                case "transporter_core_light" -> 38;
                case "transporter_pad" -> 39;
                case "holo_projector_strategic" -> 40;
                case "reactor_core_strategic" -> 41;
                case "transporter_core" -> 42;
                case "hull_field_emitter_strategic" -> 43;
                case "transporter_core_capital" -> 44;
                case "flak_cannon_capital" -> 45;
                case "belt_armor" -> 46;
                case "supercapital_armor" -> 47;
                case "nullstar_launcher_supercapital" -> 48;
                case "phaser_array_supercapital" -> 49;
                case "cloaking_device_supercapital" -> 50;
                case "beam_mount_supercapital" -> 51;
                case "spinal_mount_supercapital" -> 52;
                case "pointdefense_mount_supercapital" -> 53;
                case "cloaking_device_capital" -> 54;
                case "launcher_mount_supercapital" -> 55;
                case "tractor_emitter_supercapital" -> 56;
                case "catwalk", "structural_rib" -> 57;
                case "flak_cannon_supercapital" -> 58;
                case "transporter_core_supercapital" -> 59;
                case "survey_array_supercapital" -> 60;
                case "life_support_unit_supercapital" -> 61;
                case "power_conduit_supercapital" -> 62;
                case "power_storage_supercapital" -> 63;
                case "life_support_unit_light" -> 64;
                case "jammer_array_supercapital" -> 65;
                case "search_array_supercapital" -> 66;
                case "gravity_generator_supercapital" -> 67;
                case "launcher_magazine_supercapital" -> 68;
                case "decoy_launcher_supercapital", "reactor_core_supercapital" -> 69;
                case "shield_emitter_supercapital" -> 70;
                case "atmosphere_vent", "life_support_unit" -> 71;
                case "transporter_inhibitor_supercapital" -> 72;
                case "pattern_buffer_supercapital" -> 73;
                case "hull_field_emitter_supercapital" -> 74;
                case "launcher_magazine_light", "launcher_mount_light", "pointdefense_mount_light",
                        "search_array_light", "shield_emitter_light", "survey_array_light",
                        "tractor_emitter_light" -> 75;
                case "beam_mount", "gravity_generator", "launcher_magazine", "launcher_mount",
                        "nullstar_launcher", "nullstar_launcher_light", "pointdefense_mount",
                        "search_array", "shield_emitter", "survey_array", "tractor_emitter", "turbolift" -> 76;
                case "life_support_unit_capital" -> 77;
                case "holo_projector_supercapital" -> 78;
                case "hull_field_emitter" -> 80;
                case "phaser_array" -> 81;
                case "phaser_array_light" -> 82;
                case "beam_mount_capital", "decoy_launcher_capital", "gravity_generator_capital",
                        "jammer_array_capital", "launcher_magazine_capital", "launcher_mount_capital",
                        "nullstar_launcher_capital", "pointdefense_mount_capital", "search_array_capital",
                        "shield_emitter_capital", "spinal_mount_capital", "survey_array_capital",
                        "tractor_emitter_capital" -> 83;
                case "conn_seat", "conn_seat_back" -> 84;
                case "canopy_glass", "canopy_slope" -> 85;
                case "strategic_hull_plate" -> 86;
                case "hull_field_emitter_capital" -> 87;
                case "capital_armor" -> 88;
                case "phaser_array_capital" -> 89;
                case "power_storage_light", "reactor_core_light" -> 90;
                case "drone_bay_feed", "power_breaker", "power_generator", "power_storage", "reactor_core" -> 91;
                case "power_storage_capital", "reactor_core_capital" -> 94;
                case "warp_coil", "warp_coil_capital", "warp_coil_light", "warp_coil_strategic",
                        "warp_coil_supercapital" -> 96;
                case "breach_field" -> 97;
                case "flak_cannon" -> 98;
                case "hangar_console" -> 103;
                case "lift_engine", "lift_engine_capital", "lift_engine_strategic",
                        "lift_engine_supercapital" -> 104;
                case "hull_camera", "viewscreen" -> 106;
                case "power_conduit" -> 110;
                case "flak_cannon_light" -> 111;
                case "supercapital_hull_plate" -> 112;
                case "defense_console" -> 114;
                case "transporter_console" -> 115;
                case "captain_console", "damage_control_console", "engineering_console", "helm_console",
                        "science_console", "tactical_console", "viewscreen_console" -> 116;
                case "operations_console" -> 118;
                case "capital_hull_plate" -> 119;
                case "hull_marking_light" -> 125;
                case "main_engine", "main_engine_capital", "main_engine_strategic",
                        "main_engine_supercapital" -> 130;
                case "thruster", "thruster_capital", "thruster_strategic", "thruster_supercapital" -> 131;
                case "viewport", "viewport_panel" -> 132;
                case "light_strip" -> 133;
                default -> 109;
            };
        }
        return 109;
    }
}
