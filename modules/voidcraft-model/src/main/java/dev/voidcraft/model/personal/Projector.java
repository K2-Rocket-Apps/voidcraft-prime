package dev.voidcraft.model.personal;

/** PS-01. One tick is 1/20 s. Charge and reservoir are milli-EU, damage is whole EU. */
public final class Projector {
    public enum Phase {
        OFF, ACTIVATING, ACTIVE, DAMAGED, RECHARGING, CRITICAL, COLLAPSED, OVERHEATED, RECOVERING, DEPLETED
    }

    /** Only the full shell has matching interception and rendering. Zero disables leases server-wide. */
    public record FieldLimits(int protectionDegrees, int maxConcurrent) {
        public FieldLimits {
            if (protectionDegrees != 360) {
                throw new IllegalArgumentException("PS-01 protectionDegrees must be 360");
            }
            if (maxConcurrent < 0 || maxConcurrent > 1) {
                throw new IllegalArgumentException("PS-01 maxConcurrent must be 0 or 1 per wearer");
            }
        }
    }

    public record Rules(int capacity, int cell, int regeneration, int upkeep, int delay, int lock,
            int activation, int trip, int reset, int cooling, int heatPerEu) {
        public Rules {
            if (capacity < 1 || capacity > 10000 || cell < 1 || cell > 100000 || regeneration < 1
                    || regeneration > 10000 || upkeep < 1 || upkeep > 10000 || delay < 0 || delay > 72000
                    || lock < 1 || lock > 72000 || activation < 1 || activation >= cell || trip < 1 || trip > 100000
                    || reset < 0 || reset >= trip || cooling <= 0 || cooling > trip || heatPerEu < 1
                    || heatPerEu > 1000) {
                throw new IllegalArgumentException("Invalid projector balance");
            }
        }
    }

    public static final Rules DEFAULT = new Rules(60, 300, 5, 1, 60, 120, 5, 100, 40, 1, 2);
    public static final int DEPLOY = 36;

    public record State(int charge, int field, int heat, boolean tripped, long regenAt, long unlockAt,
            long readyAt, long tick, boolean enabled) {
        public State {
            if (charge < 0 || field < 0 || heat < 0 || tick < 0) {
                throw new IllegalArgumentException("Negative projector state");
            }
        }

        public State off() {
            return new State(charge, field, heat, tripped, regenAt, unlockAt, 0, tick, false);
        }

        public State withCharge(int amount) {
            return new State(amount, field, heat, tripped, regenAt, unlockAt, readyAt, tick, enabled);
        }

        public State activate(Rules r) {
            int cost = 1000 * r.activation;
            if (enabled || tripped || tick < unlockAt || charge <= cost) return this;
            return new State(charge - cost, field, heat, false, regenAt, unlockAt, tick + DEPLOY, tick, true);
        }

        public int available() {
            return enabled && !tripped && tick >= readyAt && tick >= unlockAt && charge > 0 ? field / 1000 : 0;
        }

        public Phase phase(Rules r) {
            if (tripped) return Phase.OVERHEATED;
            if (tick < unlockAt) return Phase.COLLAPSED;
            if (charge == 0 || !enabled && charge <= r.activation * 1000) return Phase.DEPLETED;
            if (!enabled) return Phase.OFF;
            if (tick < readyAt) return Phase.ACTIVATING;
            if (field < 1000) return Phase.RECOVERING;
            if (field <= r.capacity * 250 || heat >= r.trip * .8) return Phase.CRITICAL;
            if (field >= r.capacity * 1000) return Phase.ACTIVE;
            return tick < regenAt ? Phase.DAMAGED : Phase.RECHARGING;
        }

        /** Passive time cools a stored stack. Only a held lease can pay upkeep or rebuild. */
        public State advance(long now, Rules r) {
            if (now <= tick) return this;
            long elapsed = Math.min(now - tick, 100000000L);
            int cooled = (int) Math.max(0, heat - elapsed * r.cooling);
            boolean hot = tripped && cooled > r.reset;
            int energy = charge;
            int shield = field;
            if (enabled && !hot && now >= unlockAt && now >= readyAt) {
                int paid = Math.min(energy, r.upkeep * 50);
                energy -= paid;
                if (now >= regenAt && energy > 0) {
                    int gain = Math.min(Math.min(energy - 1, r.regeneration * 50), r.capacity * 1000 - shield);
                    energy -= gain;
                    shield += gain;
                }
            }
            return new State(energy, shield, cooled, hot, regenAt, unlockAt, readyAt, now, enabled && energy > 0);
        }

        public State absorb(int eu, Rules r) {
            if (eu <= 0 || eu > available()) throw new IllegalArgumentException("Unfunded absorption");
            int left = field - eu * 1000;
            int thermal = Math.min(r.trip, heat + eu * r.heatPerEu);
            long lock = left < 1000 ? tick + r.lock : unlockAt;
            return new State(charge, left, thermal, thermal >= r.trip, Math.max(lock, tick + r.delay),
                    lock, readyAt, tick, enabled);
        }
    }

    private Projector() {}
}
