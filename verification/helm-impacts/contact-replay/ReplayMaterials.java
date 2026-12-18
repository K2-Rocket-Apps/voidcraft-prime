package dev.voidcraft.verification.contact;

public final class ReplayMaterials {
    public record Cell(int side, int x, int y, int z, String state) {
        public long cost() {
            String k = state.substring(state.indexOf(':') + 1, state.indexOf('}'));
            return switch (k) {
                case "hull_plate", "hull_plating" -> 4000000;
                case "structural_rib", "bulkhead_plating" -> 6500000;
                case "light_strip", "wall_panel" -> 550000;
                case "viewport_panel" -> 850000;
                case "strategic_hull_plate" -> 48000000;
                case "stone", "granite", "diorite", "andesite" -> 256000;
                case "snow", "snow_block", "oak_leaves", "spruce_leaves", "birch_leaves" -> 120200;
                case "packed_ice", "ice", "dirt" -> 150500;
                case "gravel", "grass_block" -> 160600;
                case "coal_ore", "iron_ore", "emerald_ore" -> 403000;
                case "spruce_log", "oak_log", "birch_log" -> 302000;
                default -> 1600000;
            };
        }
    }
}
