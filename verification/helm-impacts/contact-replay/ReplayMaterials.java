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
                case "stone" -> 256000;
                default -> 1600000;
            };
        }
    }
}
