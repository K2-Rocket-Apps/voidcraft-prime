package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.model.lock.LockState;

/**
 * The targeting reticle (ADR-0135 Amendment 3): what marks the seat's designated contact on the view, in the
 * holotank and on the fire control board, in place of the corner box.
 *
 * <p>Brackets slam shut round the contact when it is designated. While the lock acquires, three rings turn against
 * one another and close in as the lock component's own progress fills; when the lock is made they snap, with a flash
 * and a ring that runs outward; a degraded lock is amber and breaks up; a lost one flies apart. Every state is also
 * a word beside it wherever the caller draws one: no cue here is colour alone. Reduced motion stills the turning and
 * the jitter; reduced flashing removes the flash.
 */
final class HoloReticle {

    private HoloReticle() {
    }

    /**
     * @param pen the pen, adding light
     * @param x the contact's place on the screen, or where the reticle has flown to
     * @param y the contact's place
     * @param radius the brackets' settled half-size, units
     * @param lock the seat's lock on the contact
     * @param progress the acquisition's progress, 0 to 1
     * @param motion when the designation and the lock last changed
     * @param nowMs the frame's time
     * @param small drawn small, with no centre ticks: in the holotank and on the board
     * @param config the viewer's settings
     */
    static void draw(HoloPen pen, double x, double y, double radius, LockState lock, double progress,
            ReticleMotion motion, long nowMs, boolean small, AccessibilityConfig config) {
        pen.additive();
        boolean still = config.motionReduced();
        double seconds = still ? 0.0 : nowMs / 1000.0;
        boolean degraded = lock == LockState.DEGRADED;
        boolean locked = lock == LockState.LOCKED;
        int rgb = lockRgb(lock, config);
        // A degraded lock flickers and shakes, unless the viewer has asked for neither motion nor flashing.
        boolean flicker = degraded && !still && !config.flashReduced();
        double cx = x;
        double cy = y;
        if (degraded && !still) {
            // A degraded lock will not sit still: it shakes, as the mock's does, a fresh few units every 30 ms.
            long hash = (nowMs / 30) * 0x9E3779B97F4A7C15L;
            cx += (((hash >>> 20) & 0xFF) / 255.0 - 0.5) * 2.6;
            cy += (((hash >>> 36) & 0xFF) / 255.0 - 0.5) * 2.6;
        }
        double r = radius;
        double slam = still ? 1.0 : motion.slam(nowMs);
        double bracket = r * slam;
        double arm = r * 0.55;
        double width = small ? 0.8 : 1.2;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                if (flicker && ((nowMs / 90 + sx * 3 + sy) % 5 == 0)) {
                    continue;
                }
                double px = cx + sx * bracket;
                double py = cy + sy * bracket;
                pen.line(px, py - sy * arm, px, py - sy * 2, rgb, 1.0, width);
                pen.line(px, py - sy * 2, px - sx * 2, py, rgb, 1.0, width);
                pen.line(px - sx * 2, py, px - sx * arm, py, rgb, 1.0, width);
            }
        }
        if (!small) {
            for (int axis = 0; axis < 4; axis++) {
                double dx = axis == 0 ? 1 : axis == 1 ? -1 : 0;
                double dy = axis == 2 ? 1 : axis == 3 ? -1 : 0;
                pen.line(cx + dx * r * 0.22, cy + dy * r * 0.22, cx + dx * r * 0.42, cy + dy * r * 0.42, rgb, 0.8);
            }
        }
        if (lock == LockState.ACQUIRING) {
            double p = Math.max(0.0, Math.min(1.0, progress));
            int cells = 24;
            double r1 = r * (1.4 + (1 - p) * 0.55);
            double turn = seconds * 1.6;
            for (int i = 0; i < cells; i++) {
                double from = turn + i * 2 * Math.PI / cells;
                boolean lit = i < p * cells;
                pen.arc(cx, cy, r1, from, from + 2 * Math.PI / cells * 0.62, lit ? HoloPen.VIOLET : HoloPen.CYAN,
                        lit ? 1.0 : 0.22, small ? 0.9 : 1.5);
            }
            double r2 = r * (1.75 + (1 - p) * 0.9);
            for (int i = 0; i < 3; i++) {
                double from = -seconds * 2.4 + i * 2 * Math.PI / 3;
                pen.arc(cx, cy, r2, from, from + 1.25, HoloPen.CYAN, 0.75, small ? 0.6 : 0.9);
            }
            double r3 = r * (2.1 + (1 - p) * 1.3);
            pen.ring(cx, cy, r3, HoloPen.CYAN, 0.22, 0.6);
            if (!small) {
                for (int i = 0; i < 36; i++) {
                    double angle = seconds * 0.5 + i * 2 * Math.PI / 36;
                    double length = i % 3 == 0 ? 4 : 2;
                    pen.hair(cx + Math.cos(angle) * r3, cy + Math.sin(angle) * r3,
                            cx + Math.cos(angle) * (r3 + length), cy + Math.sin(angle) * (r3 + length),
                            HoloPen.CYAN, 0.5);
                }
            }
            double chevrons = r * (2.6 - p);
            for (int i = 0; i < 4; i++) {
                chevron(pen, cx, cy, chevrons, i * Math.PI / 2 + Math.PI / 4, HoloPen.CYAN, 0.9, small ? 3 : 5);
            }
        } else if (locked || degraded) {
            int cells = 16;
            double r1 = r * 1.4;
            double turn = seconds * 0.5;
            for (int i = 0; i < cells; i++) {
                if (flicker && ((i * 7 + nowMs / 110) % 5) < 2) {
                    continue;
                }
                double from = turn + i * 2 * Math.PI / cells;
                pen.arc(cx, cy, r1, from, from + 2 * Math.PI / cells * 0.7, rgb, 1.0, small ? 1.0 : 1.6);
            }
            pen.arc(cx, cy, r * 1.62, -turn * 1.4, -turn * 1.4 + 1.1, rgb, 0.6, 0.7);
            pen.arc(cx, cy, r * 1.62, -turn * 1.4 + Math.PI, -turn * 1.4 + Math.PI + 1.1, rgb, 0.6, 0.7);
            for (int i = 0; i < 4; i++) {
                chevron(pen, cx, cy, r * 1.62, i * Math.PI / 2 + Math.PI / 4, rgb, 1.0, small ? 3 : 5);
            }
            double snap = motion.snap(nowMs);
            if (locked && snap >= 0.0 && !still) {
                pen.ring(cx, cy, r * (1.4 + snap * 3.8), HoloPen.WHITE, (1 - snap) * 0.9, 1.6);
                pen.ring(cx, cy, r * (1.4 + snap * 6.0), HoloPen.VIOLET, (1 - snap) * 0.5, 0.9);
                if (snap < 0.24 && !config.flashReduced()) {
                    pen.bloom(cx, cy, r * 3.2, HoloPen.WHITE, 0.55 * (1 - snap / 0.24));
                }
            }
        } else if (lock == LockState.BROKEN) {
            // A broken lock: a ring broken into eight pieces in the broken colour, still as the reticle is.
            for (int i = 0; i < 8; i++) {
                double from = i * Math.PI / 4;
                pen.arc(cx, cy, r * 1.4, from, from + Math.PI / 10, rgb, 0.8, small ? 1.0 : 1.4);
            }
        }
    }

    /**
     * A lock's colour: violet once made, amber when degraded, red when broken, cyan otherwise; through the viewer's
     * colour-safe palette when they have chosen it, as every other lock cue is.
     */
    static int lockRgb(LockState lock, AccessibilityConfig config) {
        if (config.colorSafePalette()) {
            dev.voidcraft.client.bridge.ConsoleState state = switch (lock) {
                case LOCKED -> dev.voidcraft.client.bridge.ConsoleState.LOCKED;
                case DEGRADED -> dev.voidcraft.client.bridge.ConsoleState.WARNING;
                case BROKEN -> dev.voidcraft.client.bridge.ConsoleState.CRITICAL;
                default -> dev.voidcraft.client.bridge.ConsoleState.NORMAL;
            };
            return dev.voidcraft.client.bridge.ConsolePalette.stateArgb(state, config) & 0xFFFFFF;
        }
        return switch (lock) {
            case LOCKED -> HoloPen.VIOLET;
            case DEGRADED -> HoloPen.AMBER;
            case BROKEN -> HoloPen.RED;
            default -> HoloPen.CYAN;
        };
    }

    /**
     * The shards of a lock just lost, flying out from where it was.
     *
     * @param shatter how far they have flown, 0 to 1
     */
    static void shards(HoloPen pen, double x, double y, double radius, double shatter) {
        if (shatter < 0.0 || shatter >= 1.0) {
            return;
        }
        pen.additive();
        for (int i = 0; i < 14; i++) {
            double angle = i * 2 * Math.PI / 14 + i;
            double out = radius * (1.4 + shatter * 0.6 * (4 + i % 3));
            pen.line(x + Math.cos(angle) * out, y + Math.sin(angle) * out, x + Math.cos(angle + 0.5) * (out + 6),
                    y + Math.sin(angle + 0.5) * (out + 6), HoloPen.RED, 1 - shatter, 1.1);
        }
    }

    private static void chevron(HoloPen pen, double x, double y, double r, double angle, int rgb, double strength,
            double size) {
        double px = x + Math.cos(angle) * r;
        double py = y + Math.sin(angle) * r;
        double ux = Math.cos(angle);
        double uy = Math.sin(angle);
        pen.line(px + ux * size - uy * size * 0.8, py + uy * size + ux * size * 0.8, px, py, rgb, strength, 1.0);
        pen.line(px + ux * size + uy * size * 0.8, py + uy * size - ux * size * 0.8, px, py, rgb, strength, 1.0);
    }
}
