"""Install the normal Helm regression tour in a disposable dev checkout only."""
import os, pathlib as p, sys
if sys.argv[2:] not in ([], ['--ridge'], ['--low-ridge'], ['--space-pair'], ['--free-pair']):
    raise SystemExit('usage: instrument.py disposable-checkout [--ridge|--low-ridge|--space-pair|--free-pair]')
root=p.Path(sys.argv[1]).resolve()
assert (root/'.git').is_dir() and root != p.Path(__file__).resolve().parents[2]
def file(name):
    f,=list((root/'modules').glob('*/src/main/java/**/'+name+'.java'))
    return f
def inject(f,old,new):
    s=f.read_text()
    assert s.count(old)==1 and new not in s
    f.write_text(s.replace(old,new))
bootstrap=file('VoidcraftClientBootstrap')
anchor='ClientTickEvents.END_CLIENT_TICK.register(client -> {'
inject(bootstrap,anchor,'dev.voidcraft.adapter.fabric.client.bridge.PlanetAscentTour.register();\n        '+anchor)
source=(root/'verification/planet-ascent-helm/PlanetAscentTour.java.txt').read_text()
# The title screen can exist while the loading overlay is still installing block models.
world_init = '    private static void createWorld(Minecraft client) {'
assert source.count(world_init) == 1
source = source.replace(world_init, world_init + '''
        if (client.getOverlay() != null) {
            return;
        }''')
source=source.replace('creating a superflat world','creating seeded test world').replace('151L','659L').replace('WorldPresets.FLAT','mountain() ? WorldPresets.NORMAL : WorldPresets.FLAT')
source=source.replace('"planet-ascent"', '"helm-crash-"+System.getenv("CRASH_TAG")')
source=source.replace('"tp @s 0 -60 0 0 0"', 'mountain() ? "tp @s -2208 150 -3490 0 0" : "tp @s 0 -60 0 0 0"')
source=source.replace('command(client, "voidcraftdev ship spawn endeavour 0 -60 30");','''command(client, mountain() ? "voidcraftdev ship spawn endeavour5 -2208 143 -3490"
            : pair() ? (second ? "voidcraftdev ship spawn endeavour 0 -60 " + System.getenv("LAUNCH_Z")
                    : "voidcraftdev ship spawn endeavour 0 -60 30")
            : second ? "voidcraftdev ship spawn endeavour5 0 -60 36" : "voidcraftdev ship spawn endeavour 0 -60 30");''')
source=source.replace('if (volume > biggestVolume)', 'if (ship.getId() != first && volume > biggestVolume)')
source=source.replace('GLFW.glfwSetWindowSize(client.getWindow().getWindow(), 1280, 720);',
                      'GLFW.glfwSetWindowSize(client.getWindow().getWindow(), 1280, 720);\n'
                      '        GLFW.glfwSetWindowPos(client.getWindow().getWindow(), 0, 0);')
source=source.replace('command(client, "time set noon");', 'command(client, "time set noon");\n'
                      '        if (mountain()) { command(client, "forceload add -2240 -3490 -2177 -2490"); }')
source=source.replace('at.y - 64', 'at.y - 360').replace('at.y + 64', 'at.y + 360')
source=source.replace('script(client);','''if (pair() && !second) {
                    first = endeavourId;
                    if (Integer.parseInt(System.getenv("LAUNCH_Z")) < -300) {
                        command(client, "forceload add -16 -1664 15 127");
                    }
                    second = true;
                    command(client, "tp @s 0 -60 " + System.getenv("LAUNCH_Z"));
                    phase = Phase.START;
                    waitTicks = 80;
                    return;
                }
                STEPS.clear(); stepIndex=0; script(client);''')
source=source.replace('LOGGER.warn("{} TIMEOUT {} after {} attempts", TAG, step.label(), stepAttempts);',
                      'LOGGER.error("{} FAILED timeout at {}", TAG, step.label()); phase=Phase.DONE; return;')
source=source.replace('mouseOnSlider(client, 1.0,','mouseOnSlider(client, mountain() ? 0.28 : pair() || second ? 1.0 : 0.65,')
a=source.index('        add("up"')
b=source.index('    private static void status',a)
source=source[:a]+'''        if (!pair() || second) {
            add("fly", 1, () -> pressKey(client, pair() ? "voidcraft.helm.forward" : "voidcraft.helm.up"));
        }
    }

    private static boolean mountain() { return MODE.equals("mountain"); }
    private static boolean pair() { return MODE.equals("pair"); }
    private static long first;
    private static int stopTick;
    private static boolean second;

    private static void watch(Minecraft client) {
        if (client.player == null || client.level == null) { return; }
        watchTicks++;
        if (watchTicks % 5 == 0 || (mountain() && stopTick == 0)) {
            for (Ship ship : ValkyrienSkies.getShipsIntersecting(client.level,
                    new AABBd(-3000, -120, -3900, 3000, 2500, 3000))) {
                var v = ship.getVelocity();
                var p = ship.getTransform().getPositionInWorld();
                if (ship.getId() == endeavourId && !pair() && !second && stopTick == 0
                        && p.y() >= (mountain() ? 108 : -10)) {
                    pressKey(client, "voidcraft.helm.all_stop");
                    stopTick = watchTicks;
                }
                if (mountain() && ship.getId() == endeavourId && watchTicks % 5 == 0) {
                    var camera = client.gameRenderer.getMainCamera();
                    int resident = 0;
                    int compiled = 0;
                    int sampled = 0;
                    // ViewArea wraps section indices outside its radius. Never count a wrapped alias.
                    int radius = client.options.getEffectiveRenderDistance();
                    for (int dx = -16; dx <= 16; dx += 16) {
                        for (int dz = 0; dz <= 64; dz += 16) {
                            var probe = net.minecraft.core.BlockPos.containing(p.x() + dx, p.y() - 2, p.z() + dz);
                            if (Math.abs((probe.getX() >> 4) - (client.player.getBlockX() >> 4)) >= radius
                                    || Math.abs((probe.getZ() >> 4) - (client.player.getBlockZ() >> 4)) >= radius) {
                                continue;
                            }
                            sampled++;
                            if (client.level.hasChunkAt(probe)) {
                                resident++;
                                if (client.levelRenderer.isChunkCompiled(probe)) { compiled++; }
                            }
                        }
                    }
                    LOGGER.info("HELMVIEW {} {} {} {} {} {} {} {} {} {} {} {}", watchTicks, ship.getId(),
                            sampled, resident, compiled, camera.getPosition(), camera.getYRot(), camera.getXRot(),
                            client.levelRenderer.isChunkCompiled(camera.getBlockPosition()),
                            client.player.getBoundingBox(), client.player.getPose(), client.levelRenderer.getChunkStatistics());
                }
                LOGGER.info("{} WATCH {} id={} pos={} {} {} velocity={} {} {}", TAG, watchTicks,
                        ship.getId(), p.x(), p.y(), p.z(), v.x(), v.y(), v.z());
            }
        }
        if (watchTicks == 3) {
            grab(client, "helm-"+MODE+"-"+second);
        }
        if (!mountain() && !second) {
            if (pair() || stopTick > 0 && watchTicks >= stopTick + 75) {
                first = endeavourId;
                client.player.closeContainer();
                command(client, "gamemode creative");
                command(client, pair() ? "tp @s 0 -60 " + System.getenv("LAUNCH_Z") : "tp @s 0 -60 16");
                second = true;
                watchTicks=0;
                waitTicks=50;
                phase=Phase.START;
            }
            return;
        }
        if (mountain() && stopTick > 0 && watchTicks == stopTick + 32) { mouseOnSlider(client, 1, "click"); }
        if (mountain() && stopTick > 0 && watchTicks == stopTick + 36) { mouseOnSlider(client, 1, "release"); }
        if (mountain() && stopTick > 0 && watchTicks == stopTick + 50) { pressKey(client, "voidcraft.helm.forward"); }
        if (mountain() && stopTick > 0 && watchTicks == stopTick + 60 && client.screen instanceof HelmConsoleScreen screen) {
            screen.keyPressed(GLFW.GLFW_KEY_V, 0, 0);
            screen.keyReleased(GLFW.GLFW_KEY_V, 0, 0);
        }
        if (watchTicks == 34 || watchTicks == 82 || watchTicks == 175) {
            grab(client, "impact-"+MODE+"-"+watchTicks);
        }
        if (watchTicks == 205 || watchTicks == 410) { command(client, "voidcraftdev collision stats"); }
        if (watchTicks > (mountain() || pair() ? 1700 : 650)) {
            LOGGER.info("{} DONE", TAG);
            phase = Phase.DONE;
            client.stop();
        }
    }

'''+source[b:]
if sys.argv[2:] == ['--low-ridge']:
    source=source.replace('mountain() ? 108 : -10', 'mountain() ? 96 : -10')
if sys.argv[2:] in (['--space-pair'], ['--free-pair']):
    # This fixture creates two ships in a fresh world. VS engine IDs still
    # identify the render transforms. Only Voidcraft keys go to collide.
    source=source.replace('"tp @s 0 -60 0 0 0"', '"execute in voidcraft:space run tp @s 0 120 0 0 0"')
    source=source.replace(' 0 -60 ', ' 0 120 ')
    source=source.replace('if (pair() && !second) {', '''if (pair()) {
                    command(client, second ? "voidcraftdev collide shields 2 off"
                            : "voidcraftdev collide shields 1 off");
                }
                if (pair() && !second) {''')
    # Allow the setup engineer to finish before starting the other ship.
    source=source.replace('waitTicks = 200;', 'waitTicks = 420;')
    if sys.argv[2:] == ['--free-pair']:
        # SandboxScenario.endeavour lays an asymmetric 29 x 57 pad.
        source=source.replace('if (pair() && !second) {', '''if (pair()) {
                    int centre = second ? Integer.parseInt(System.getenv("LAUNCH_Z")) + 48 : 78;
                    command(client, "fill -14 120 " + (centre - 22) + " 14 120 " + (centre + 34)
                            + " minecraft:air replace minecraft:packed_ice");
                }
                if (pair() && !second) {''')
    source=source.replace('add("survival"', '''add("defenses", 10, () -> {
            command(client, "voidcraftdev collide shields 1 off");
            command(client, "voidcraftdev collide shields 2 off");
        });
        add("survival"''')
    source=source.replace('mountain() || pair() ? 1700 : 650',
                          'Integer.parseInt(System.getenv("WATCH_LENGTH"))')
    source=source.replace('watchTicks == 410)', 'watchTicks == 410 || watchTicks == 780)')
    source=source.replace('if (mountain() && stopTick > 0 && watchTicks == stopTick + 60',
                          'if (pair() && watchTicks == 60')
elif sys.argv[2:]:
    source=source.replace('-2208 ', '-2172 ')
    source=source.replace('waitTicks = 100;', 'waitTicks = 720;', 1)
    source=source.replace('mouseOnSlider(client, 1,', 'mouseOnSlider(client, Double.parseDouble(System.getenv("POWER_SHARE")),')
    source=source.replace('if (mountain()) { command(client, "forceload add -2240 -3490 -2177 -2490"); }',
                          """if (mountain()) {
            for (int z = -3520; z < -2400; z += 256) {
                command(client, "forceload add -2304 " + z + " -2113 " + (z + 255));
            }
        }""")
if os.environ.get('HELM_REPLICA') == '1' and sys.argv[2:] in (['--space-pair'], ['--free-pair']):
    from client_delivery import instrument
    source = instrument(source)
(bootstrap.parent/'bridge/PlanetAscentTour.java').write_text(source)
anchor='collisionWitnesses.discover(active.ships().tick(), collisionSettings, System.nanoTime());'
inject(file('VoidcraftBootstrap'),anchor,anchor+'''
            var testReport = collisionWitnesses.latest();
            if (!testReport.counts().isEmpty()) {
                System.out.println("HELMTRACE " + active.ships().tick().tick() + " " + testReport.counts()
                        + " " + shipCrash.describe() + " " + groundCrash.describe());
                java.util.function.Function<dev.voidcraft.model.collision.CollisionWitness.Body,
                        dev.voidcraft.model.space.WorldVector> velocityAfter = body -> {
                    var motion = body.after().kinematics();
                    var centre = motion.frame().toWorld(motion.mass().centreOfMassInModel());
                    var lever = motion.frame().toWorld(body.point()).minus(centre);
                    return motion.linearVelocityMetresPerSecond()
                            .plus(motion.angularVelocityRadiansPerSecond().cross(lever));
                };
                for (var event : testReport.results()) {
                    event.witness().ifPresent(w -> System.out.println("HELMHIT " + event.callback() + " "
                            + event.reason() + " " + w.closingSpeed() + " " + w.normal() + " " + w.point()
                            + " bodies=" + event.bodyA().ship().value() + "/"
                            + event.shipB().map(h -> Long.toString(h.ship().value())).orElse("ground")
                            + " departure=" + velocityAfter.apply(w.bodyA()).minus(
                                    w.bodyB() instanceof dev.voidcraft.model.collision.CollisionWitness.Body other
                                            ? velocityAfter.apply(other)
                                            : new dev.voidcraft.model.space.WorldVector(0, 0, 0)).dot(w.normal())
                            + " anchor=" + w.bodyA().cell()
                            + " impulseResidual=" + w.impulseResidual()));
                }
            }''')
anchor='ShipKinematics b = after.sample().kinematics();'
inject(file('CollisionWitnessTracker'),anchor,anchor+'''
        {
            var fromSpin = a.frame().toModel(a.angularVelocityRadiansPerSecond());
            var toSpin = b.frame().toModel(b.angularVelocityRadiansPerSecond());
            var v0 = a.linearVelocityMetresPerSecond();
            var v1 = b.linearVelocityMetresPerSecond();
            double m0 = a.mass().massKg(), m1 = b.mass().massKg();
            System.out.println("HELMNATIVE " + callback + " " + ship.ship().value() + " "
                    + before.sample().capturedNanos() + " " + after.sample().capturedNanos() + " "
                    + System.nanoTime() + " " + m0 + " " + m1 + " " + a.mass().centreOfMassInModel() + " "
                    + b.mass().centreOfMassInModel() + " " + a.momentOfInertia() + " " + b.momentOfInertia());
            System.out.println("HELMENERGY " + callback + " " + ship.ship().value() + " "
                    + .5 * m0 * v0.dot(v0) + " " + .5 * m1 * v1.dot(v1) + " "
                    + .5 * fromSpin.dot(a.momentOfInertia().times(fromSpin)) + " "
                    + .5 * toSpin.dot(b.momentOfInertia().times(toSpin)) + " "
                    + before.knownLinearAcceleration().map(g ->
                            .5 * m0 * before.deltaSeconds() * g.dot(v0.plus(v1))).orElse(Double.NaN)
                    + " " + before.motionGeneration() + " " + after.motionGeneration() + " "
                    + geometry.motionGeneration(ship) + " " + geometry.onlyHullRemovalsSince(ship,
                            before.motionGeneration()) + " " + m0 + " " + m1);
            var com = a.frame().toWorld(a.mass().centreOfMassInModel());
            System.out.println("HELMSTEP " + callback + " " + ship.ship().value()
                    + " " + before.motionGeneration() + " " + after.motionGeneration()
                    + " " + geometry.motionGeneration(ship) + " " + a.mass().massKg()
                    + " " + com + " " + a.linearVelocityMetresPerSecond() + " " + b.linearVelocityMetresPerSecond()
                    + " " + a.angularVelocityRadiansPerSecond() + " " + b.angularVelocityRadiansPerSecond()
                    + " " + before.knownLinearAcceleration() + " " + a.frame().rotation()
                    + " " + b.frame().rotation() + " " + b.frame().toWorld(a.mass().centreOfMassInModel()));
        }''')
anchor='    private void durable(Live episode) {'
inject(file('ContactEpisodeBook'),anchor,anchor+'''
        var balance = episode.ledger;
        System.out.println("HELMBALANCE " + episode.id + " " + episode.first.callback() + " " + tick + " "
                + episode.id.a().value() + " " + episode.id.b().map(k -> Long.toString(k.value())).orElse("ground")
                + " " + balance.generated() + " " + balance.pending() + " " + balance.reserved() + " "
                + balance.consumed() + " " + balance.releasedTotal() + " " + balance.released());''')
anchor='\n        episode.ledger = next;\n'
inject(file('ContactEpisodeBook'),anchor,anchor+'''
        System.out.println("HELMPAID " + episode.id + " " + slice.sequence() + " " + tick + " "
                + receipt.consumedA() + " " + receipt.consumedB() + " " + receipt.outcome());\n''')

anchor='            episode.separated = true;'
inject(file('ContactEpisodeBook'),anchor,anchor+'\n            System.out.println("HELMSEPARATED " + episode.id);')

# A continuing witness can represent a different structural contact on the same body.
# Measure the hypothetical ceiling separately. It cannot be added to the episode.
anchor='                    episode.continuing += impacts.size();'
inject(file('ContactEpisodeBook'),anchor,anchor+'''
                    for (var later : impacts) {
                        var solution = ContactMath.solve(later, RESTITUTION);
                        long ideal = solution instanceof ContactSolution.Solved solved
                                ? solved.trace().ledger().authorizedJoules().value() : 0;
                        var ceiling = ImpactBudget.measure(later, ideal, sharing);
                        System.out.println("HELMSUPPRESSED " + episode.id + " " + episode.first.callback() + " "
                                + at.callback() + " " + later.bodyA().beforeResponse().callback() + " "
                                + later.bodyA().after().callback() + " " + ideal + " " + ceiling.loss() + " "
                                + ceiling.slide() + " " + ceiling.normal() + " " + later.point());
                    }''')

# Only a successful P8 removal can prove rock excavation. The driver counters
# on the following server tick provide an independent check of its price.
anchor = '''cuts.add(new Cell(() -> materials.terrainMaterial(dimension, cell).value().equals(sample)
                        && edit.get().remove(), cost));'''
inject(file('TerrainFracture'), anchor, '''cuts.add(new Cell(() -> {
                    if (!materials.terrainMaterial(dimension, cell).value().equals(sample)
                            || !edit.get().remove()) { return false; }
                    System.out.println("HELMEXCAVATION " + sample.get().type() + " " + cost);
                    return true;
                }, cost));''')

# Record committed changes for the vertical flight support audit, including temporary fields.
anchor = '''                record.collisionEdit(onlyFieldPhases, !notifyStructure && removed && !added && !replaced,
                        oldGeneration, beganRemoval, removedCells);'''
inject(file('VsShipAdapter'), anchor, '''                long helmGeneration = record.collisionMotionGeneration().get();
''' + anchor + '''
                System.out.println("HELMCUT " + beganRemoval + " " + record.key().value()
                        + " " + helmGeneration + " " + removedCells.size());
                System.out.println("HELMCHANGE " + System.nanoTime() + " " + record.key().value()
                        + " " + helmGeneration + " " + record.collisionMotionGeneration().get()
                        + " " + plan.mutations());''')

# Track individual plans as well as the driver's final outcome. A split
# describes offers to each hull. Only HELMPAID proves a committed debit.
anchor = '        Outcome outcome = new Outcome(now, id, what, a, b, crushedA, crushedB);'
inject(file('ShipCrashDriver'), anchor, anchor + '''
        System.out.println("HELMSPLIT " + id + " " + now + " " + a + " " + b + " "
                + crushedA + " " + crushedB + " " + what);''')
anchor = '        if (stale(planA) || stale(planB)) {'
inject(file('ShipCrashDriver'), anchor, '''        System.out.println("HELMPAGE " + id + " " + now + " "
                + (planA == null ? "absent" : planA.stop()) + " "
                + (planB == null ? "absent" : planB.stop()));
''' + anchor)
