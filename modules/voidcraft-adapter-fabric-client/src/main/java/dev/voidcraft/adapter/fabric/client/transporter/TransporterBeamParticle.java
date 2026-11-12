package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations;
import dev.voidcraft.model.space.WorldPoint;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

/**
 * A mote or a spark of a transporter beam (plan section 14.3): placed by its offset from the slot it belongs to, which
 * is re-read every tick, so it rides a moving deck rather than trailing behind it in world space. Counted against its
 * effect's budget and the client's while it lives. Client thread only.
 */
final class TransporterBeamParticle extends TextureSheetParticle {

    /** The most particles one transport keeps alive. */
    static final int MAX_PER_EFFECT = 64;
    /** The most this client keeps alive across every transport. */
    static final int MAX_TOTAL = 512;

    private static final AtomicInteger TOTAL = new AtomicInteger();
    private static SpriteSet motes;
    private static SpriteSet sparks;

    private final Supplier<WorldPoint> anchor;
    private final AtomicInteger budget;
    private double angle;
    private double radius;
    private double height;
    private final double spin;
    private final double rise;
    private final double drift;
    private boolean counted = true;

    private TransporterBeamParticle(ClientLevel level, WorldPoint at, Supplier<WorldPoint> anchor,
            AtomicInteger budget, Motion motion, float[] rgb, SpriteSet sprites) {
        super(level, at.x(), at.y(), at.z());
        this.anchor = anchor;
        this.budget = budget;
        this.angle = motion.angle();
        this.radius = motion.radius();
        this.height = motion.height();
        this.spin = motion.spin();
        this.rise = motion.rise();
        this.drift = motion.drift();
        this.lifetime = motion.lifetime();
        this.gravity = 0.0f;
        this.hasPhysics = false;
        this.quadSize = motion.size();
        setColor(rgb[0], rgb[1], rgb[2]);
        this.alpha = 0.9f;
        pickSprite(sprites);
        place();
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
    }

    /**
     * How a particle moves about its slot.
     *
     * @param angle where round the slot it starts, radians
     * @param radius how far out, metres
     * @param height how far up, metres
     * @param spin radians a tick round the slot
     * @param rise metres a tick upward (negative to settle)
     * @param drift metres a tick outward (negative to converge)
     * @param lifetime ticks
     * @param size its quad's half-width, metres
     */
    record Motion(double angle, double radius, double height, double spin, double rise, double drift, int lifetime,
            float size) {
    }

    /** Registers both particles' sprite sets; once. */
    static void registerAll() {
        ParticleFactoryRegistry.getInstance().register(TransporterRegistrations.MOTE, sprites -> {
            motes = sprites;
            return new Provider(sprites);
        });
        ParticleFactoryRegistry.getInstance().register(TransporterRegistrations.SPARK, sprites -> {
            sparks = sprites;
            return new Provider(sprites);
        });
    }

    /**
     * Adds one particle, when both budgets allow it.
     *
     * @param level the level
     * @param spark a spark rather than a mote
     * @param anchor the slot's place now, or null once it is gone
     * @param budget its effect's count
     * @param motion how it moves
     * @param rgb its colour
     * @return whether it was added
     */
    static boolean emit(ClientLevel level, boolean spark, Supplier<WorldPoint> anchor, AtomicInteger budget,
            Motion motion, float[] rgb) {
        SpriteSet sprites = spark ? sparks : motes;
        WorldPoint at = anchor.get();
        if (sprites == null || at == null || budget.get() >= MAX_PER_EFFECT || TOTAL.get() >= MAX_TOTAL) {
            return false;
        }
        budget.incrementAndGet();
        TOTAL.incrementAndGet();
        net.minecraft.client.Minecraft.getInstance().particleEngine
                .add(new TransporterBeamParticle(level, at, anchor, budget, motion, rgb, sprites));
        return true;
    }

    /** @return how many beam particles this client keeps alive */
    static int alive() {
        return TOTAL.get();
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        if (age++ >= lifetime || anchor.get() == null) {
            remove();
            return;
        }
        angle += spin;
        height = Math.max(0.0, height + rise);
        radius = Math.max(0.02, radius + drift);
        alpha = 0.9f * (1.0f - (float) age / lifetime);
        place();
    }

    @Override
    public void remove() {
        super.remove();
        if (counted) {
            counted = false;
            if (budget != null) {
                budget.decrementAndGet();
            }
            TOTAL.decrementAndGet();
        }
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    @Override
    protected int getLightColor(float partialTick) {
        return 0xF000F0;
    }

    private void place() {
        WorldPoint at = anchor.get();
        if (at == null) {
            return;
        }
        setPos(at.x() + Math.cos(angle) * radius, at.y() + height, at.z() + Math.sin(angle) * radius);
    }

    /** What {@code /particle voidcraft:transporter_mote} makes: a mote that drifts up where it was put. */
    private static final class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        private Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                double dx, double dy, double dz) {
            WorldPoint at = new WorldPoint(x, y, z);
            TOTAL.incrementAndGet();
            return new TransporterBeamParticle(level, at, () -> at, new AtomicInteger(1),
                    new Motion(0, 0, 0, 0, 0.02, 0, 30, 0.06f), new float[] {0.6f, 0.86f, 1.0f}, sprites);
        }
    }
}
