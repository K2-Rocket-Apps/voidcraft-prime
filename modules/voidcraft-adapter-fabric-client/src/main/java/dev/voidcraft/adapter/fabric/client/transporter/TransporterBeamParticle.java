package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations;
import java.util.UUID;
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
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * A mote or a spark of the plain transporter beam (plan section 14.3): placed by its offset from the stand it belongs
 * to, round and up that stand's own axis, which is re-read every tick, so it rides a moving, tilted deck rather than
 * trailing behind it in world space. Counted against its passenger's budget and the client's while it lives. Client
 * thread only.
 */
final class TransporterBeamParticle extends TextureSheetParticle {

    /** The most particles one passenger's beam keeps alive, its two ends together. */
    static final int MAX_PER_PASSENGER = 64;
    /** The most this client keeps alive across every transport. */
    static final int MAX_TOTAL = 512;

    private static final AtomicInteger TOTAL = new AtomicInteger();
    private static SpriteSet motes;
    private static SpriteSet sparks;

    private final Supplier<TransportScene.Stand> anchor;
    private final AtomicInteger budget;
    private double angle;
    private double radius;
    private double height;
    private final double spin;
    private final double rise;
    private final double drift;
    private boolean counted = true;

    private TransporterBeamParticle(ClientLevel level, TransportScene.Stand at, Supplier<TransportScene.Stand> anchor,
            AtomicInteger budget, Motion motion, float[] rgb, SpriteSet sprites) {
        super(level, at.feet().x, at.feet().y, at.feet().z);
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
     * How a particle moves about its stand.
     *
     * @param angle where round the stand's axis it starts, radians
     * @param radius how far out, metres
     * @param height how far up the axis, metres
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
     * @param anchor the stand now, or null once it is gone
     * @param budget its passenger's count
     * @param motion how it moves
     * @param rgb its colour
     * @return whether it was added
     */
    static boolean emit(ClientLevel level, boolean spark, Supplier<TransportScene.Stand> anchor, AtomicInteger budget,
            Motion motion, float[] rgb) {
        SpriteSet sprites = spark ? sparks : motes;
        TransportScene.Stand at = anchor.get();
        if (sprites == null || at == null || budget.get() >= MAX_PER_PASSENGER || TOTAL.get() >= MAX_TOTAL) {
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
        TransportScene.Stand at = anchor.get();
        if (at == null) {
            return;
        }
        Vector3f across = new Vector3f();
        Vector3f along = new Vector3f();
        PlainTransportBeam.basis(at.up(), across, along);
        double cos = Math.cos(angle) * radius;
        double sin = Math.sin(angle) * radius;
        Vector3d feet = at.feet();
        Vector3f up = at.up();
        setPos(feet.x + across.x * cos + along.x * sin + up.x * height,
                feet.y + across.y * cos + along.y * sin + up.y * height,
                feet.z + across.z * cos + along.z * sin + up.z * height);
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
            TransportScene.Stand at = new TransportScene.Stand(new UUID(0, 0), false, new Vector3d(x, y, z),
                    new Vector3f(0.0f, 1.0f, 0.0f), BeamDeck.OPEN_METRES, false, 1.8, 0.0f);
            TOTAL.incrementAndGet();
            return new TransporterBeamParticle(level, at, () -> at, new AtomicInteger(1),
                    new Motion(0, 0, 0, 0, 0.02, 0, 30, 0.06f), new float[] {0.6f, 0.86f, 1.0f}, sprites);
        }
    }
}
