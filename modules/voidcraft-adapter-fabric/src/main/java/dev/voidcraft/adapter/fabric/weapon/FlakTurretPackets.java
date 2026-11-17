package dev.voidcraft.adapter.fabric.weapon;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The two wire forms the flak turret is drawn from (Issue #716), server to client.
 *
 * <p>{@link Shot} is an <b>event</b>: one shell left one mount, sent once to the clients that could see
 * it, so the barrel recoils on the tick the server fired and the turret is turned onto the heading the
 * shell actually took. {@link Status} is a small <b>state stream</b>: where each of one ship's turrets is
 * laying (toward its locked target), whether it is tracking and how charged its capacitor is, sent only
 * when it changes and refreshed slowly. Neither carries a component key, a target identity or a ship key:
 * cells are the shipyard block positions the client already renders, and the ship is named by the
 * Valkyrien Skies id it already holds. Every direction is ship-local, so a turret stays on its target
 * however the hull moves or turns between packets.
 */
public final class FlakTurretPackets {

    /** One shell fired. */
    public static final ResourceLocation SHOT_CHANNEL = new ResourceLocation("voidcraft", "flak_shot");

    /** One shell's burst. */
    public static final ResourceLocation BURST_CHANNEL = new ResourceLocation("voidcraft", "flak_burst");

    /** One committed flak hit on a shield face or a hull (Stage 6): the pepper, the sparks. */
    public static final ResourceLocation IMPACT_CHANNEL = new ResourceLocation("voidcraft", "flak_impact");

    /** {@link Impact#kind()}: a shield face absorbed the hit. */
    public static final int IMPACT_SHIELD = 0;
    /** {@link Impact#kind()}: light plating took it: soft sparks, debris and smoke. */
    public static final int IMPACT_HULL_LIGHT = 1;
    /** {@link Impact#kind()}: heavy armour took most of it: hard white sparks and ricochets. */
    public static final int IMPACT_HULL_HEAVY = 2;

    /** One ship's turret lay and charge. */
    public static final ResourceLocation STATUS_CHANNEL = new ResourceLocation("voidcraft", "flak_turret");

    /** The most turrets one status packet carries; a ship with more sends the first this many. */
    public static final int MAX_TURRETS = 32;

    private FlakTurretPackets() {
    }

    /**
     * One shell.
     *
     * @param shipId the firing ship's VS id
     * @param x the mount's shipyard x
     * @param y the mount's shipyard y
     * @param z the mount's shipyard z
     * @param grade the class ordinal
     * @param barrageIndex the shell's place in a Barrage, or -1 for a single shot
     * @param headingX ship-local heading x
     * @param headingY ship-local heading y
     * @param headingZ ship-local heading z
     * @param shellId the shell's projectile visual id, so its tracer is drawn at its class's size
     */
    public record Shot(long shipId, int x, int y, int z, int grade, int barrageIndex,
            float headingX, float headingY, float headingZ, long shellId) {
    }

    /**
     * One shell's burst, in world space.
     *
     * @param shellId the shell's projectile visual id, the burst's seed
     * @param x world x
     * @param y world y
     * @param z world z
     * @param grade the class ordinal
     * @param trigger the fuse that fired it, {@code FlakFuseTrigger} ordinal
     * @param shipHits how many hulls it reached
     */
    public record Burst(long shellId, double x, double y, double z, int grade, int trigger, int shipHits) {
    }

    /**
     * One committed flak hit, ship-local (Stage 6). Sent only from a damage outcome the engine committed for a flak
     * shell's request, never from a guess, so every flash on a shield and every spark on a hull is a hit that landed.
     *
     * @param shipId the struck ship's VS id
     * @param kind {@link #IMPACT_SHIELD}, {@link #IMPACT_HULL_LIGHT} or {@link #IMPACT_HULL_HEAVY}
     * @param grade the firing cannon's class ordinal
     * @param x ship-local x of the hit: the shield anchor, or the hull impact point
     * @param y ship-local y
     * @param z ship-local z
     * @param normalX ship-local x of the outward direction at the hit: the face's outward axis, or back along
     *     the fragments' path for a hull
     * @param normalY ship-local y
     * @param normalZ ship-local z
     * @param region the shield region ordinal; -1 for a hull hit
     * @param colour the shield's colour wire id; 0 for a hull hit
     * @param cap the shield face's ripple radius cap, metres; 0 for a hull hit
     * @param halfU the shield face's half extent along its first tangent; 0 for a hull hit
     * @param halfV the shield face's half extent along its second tangent; 0 for a hull hit
     * @param intensity the hit's share of a full shell's energy, 0 to 1
     * @param seed the shell's visual id, from which every client derives the same flashes and sparks
     */
    public record Impact(long shipId, int kind, int grade, double x, double y, double z,
            float normalX, float normalY, float normalZ, int region, int colour, float cap, float halfU,
            float halfV, float intensity, long seed) {
        public Impact {
            intensity = Math.max(0f, Math.min(1f, Float.isFinite(intensity) ? intensity : 0f));
        }
    }

    /**
     * One turret's lay.
     *
     * @param x the mount's shipyard x
     * @param y the mount's shipyard y
     * @param z the mount's shipyard z
     * @param aimX ship-local aim x, toward its target; zero when it has none
     * @param aimY ship-local aim y
     * @param aimZ ship-local aim z
     * @param tracking whether it is laid on a locked target
     * @param charge its capacitor, 0 to 255
     */
    public record Turret(int x, int y, int z, float aimX, float aimY, float aimZ, boolean tracking, int charge) {
        public Turret {
            charge = Math.max(0, Math.min(255, charge));
        }
    }

    /**
     * One ship's turrets.
     *
     * @param shipId the ship's VS id
     * @param turrets at most {@link #MAX_TURRETS}
     */
    public record Status(long shipId, List<Turret> turrets) {
        public Status {
            Objects.requireNonNull(turrets, "turrets");
            turrets = List.copyOf(turrets.size() > MAX_TURRETS ? turrets.subList(0, MAX_TURRETS) : turrets);
        }
    }

    public static void write(FriendlyByteBuf buf, Shot shot) {
        buf.writeLong(shot.shipId());
        buf.writeInt(shot.x());
        buf.writeInt(shot.y());
        buf.writeInt(shot.z());
        buf.writeByte(shot.grade());
        buf.writeByte(shot.barrageIndex());
        buf.writeFloat(shot.headingX());
        buf.writeFloat(shot.headingY());
        buf.writeFloat(shot.headingZ());
        buf.writeLong(shot.shellId());
    }

    public static Shot readShot(FriendlyByteBuf buf) {
        return new Shot(buf.readLong(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readByte(), buf.readByte(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readLong());
    }

    public static void write(FriendlyByteBuf buf, Burst burst) {
        buf.writeLong(burst.shellId());
        buf.writeDouble(burst.x());
        buf.writeDouble(burst.y());
        buf.writeDouble(burst.z());
        buf.writeByte(burst.grade());
        buf.writeByte(burst.trigger());
        buf.writeByte(Math.max(0, Math.min(127, burst.shipHits())));
    }

    public static Burst readBurst(FriendlyByteBuf buf) {
        return new Burst(buf.readLong(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readByte(),
                buf.readByte(), buf.readByte());
    }

    public static void write(FriendlyByteBuf buf, Impact impact) {
        buf.writeLong(impact.shipId());
        buf.writeByte(impact.kind());
        buf.writeByte(impact.grade());
        // Doubles: a ship-local point is in the shipyard, millions of blocks out, where a float's step is metres.
        buf.writeDouble(impact.x());
        buf.writeDouble(impact.y());
        buf.writeDouble(impact.z());
        buf.writeFloat(impact.normalX());
        buf.writeFloat(impact.normalY());
        buf.writeFloat(impact.normalZ());
        buf.writeByte(impact.region());
        buf.writeByte(impact.colour());
        buf.writeFloat(impact.cap());
        buf.writeFloat(impact.halfU());
        buf.writeFloat(impact.halfV());
        buf.writeFloat(impact.intensity());
        buf.writeLong(impact.seed());
    }

    public static Impact readImpact(FriendlyByteBuf buf) {
        return new Impact(buf.readLong(), buf.readByte(), buf.readByte(), buf.readDouble(), buf.readDouble(),
                buf.readDouble(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readByte(), buf.readByte(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readLong());
    }

    public static void write(FriendlyByteBuf buf, Status status) {
        buf.writeLong(status.shipId());
        buf.writeByte(status.turrets().size());
        for (Turret turret : status.turrets()) {
            buf.writeInt(turret.x());
            buf.writeInt(turret.y());
            buf.writeInt(turret.z());
            buf.writeFloat(turret.aimX());
            buf.writeFloat(turret.aimY());
            buf.writeFloat(turret.aimZ());
            buf.writeBoolean(turret.tracking());
            buf.writeByte(turret.charge());
        }
    }

    /** Reads a status; a count past {@link #MAX_TURRETS} is refused rather than trusted. */
    public static Status readStatus(FriendlyByteBuf buf) {
        long shipId = buf.readLong();
        int count = buf.readUnsignedByte();
        if (count > MAX_TURRETS) {
            throw new IllegalArgumentException("too many flak turrets in one status: " + count);
        }
        List<Turret> turrets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            turrets.add(new Turret(buf.readInt(), buf.readInt(), buf.readInt(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readBoolean(), buf.readUnsignedByte()));
        }
        return new Status(shipId, turrets);
    }
}
