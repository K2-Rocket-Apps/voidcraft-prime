package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Everything a run starts from. The same scene gives the same run.
 *
 * @param bodies    in the order they are given to the region
 * @param groundTop the highest place there can be ground, for the judge
 * @param steps     how long the run may last
 */
public record Scene(String title, MaterialTable table, RegionConfig config, List<LabBody> bodies,
        List<Meeting> meetings, GroundSource ground, int groundTop, List<OutsideForce> outside, int steps) {

    public Scene {
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(config, "config");
        bodies = List.copyOf(bodies);
        meetings = List.copyOf(meetings);
        Objects.requireNonNull(ground, "ground");
        outside = List.copyOf(outside);
    }

    /** A scene in open space, with nothing pulling. */
    public static Scene inSpace(String title, MaterialTable table, List<LabBody> bodies, List<Meeting> meetings,
            int steps) {
        return new Scene(title, table, RegionConfig.STANDARD, bodies, meetings, GroundSource.space(),
                Integer.MIN_VALUE, List.of(), steps);
    }

    /** The same scene with the bodies named in the other order. Nothing about the crash may change. */
    public Scene swapped() {
        List<LabBody> other = new ArrayList<>(bodies);
        Collections.reverse(other);
        return new Scene(title + ", other order", table, config, other, meetings.stream().map(Meeting::swapped)
                .toList(), ground, groundTop, outside, steps);
    }

    public Scene withWorkers(int workers) {
        return with(config.withWorkers(workers));
    }

    /** The same scene for another number of steps. */
    public Scene lasting(int count) {
        return new Scene(title, table, config, bodies, meetings, ground, groundTop, outside, count);
    }

    /** The same scene with other limits on the work of a region. */
    public Scene with(RegionConfig other) {
        return new Scene(title, table, other, bodies, meetings, ground, groundTop, outside, steps);
    }

    /** The same scene with more bodies in it that are to meet nobody. */
    public Scene and(List<LabBody> others) {
        List<LabBody> all = new ArrayList<>(bodies);
        all.addAll(others);
        return new Scene(title + " with " + others.size() + " more", table, config, all, meetings, ground, groundTop,
                outside, steps);
    }

    /** The same scene, with the bodies called something else and all of it moved. */
    public Scene renamed(String prefix, WorldVector moved) {
        List<LabBody> other = bodies.stream().map(body -> new LabBody(prefix + body.name(), body.kind(), body.hull(),
                new BodyMotion(body.motion().pivot().plus(moved), body.motion().rotation(), body.motion().velocity(),
                        body.motion().spin()), body.struts())).toList();
        return new Scene(title, table, config, other, meetings.stream().map(meeting -> new Meeting(
                prefix + meeting.first(), meeting.second().map(name -> prefix + name), meeting.along())).toList(),
                ground, groundTop, outside, steps);
    }

    /** The same scene, with everything in it flying along at one steady speed. It must be in open space. */
    public Scene flying(WorldVector speed) {
        if (groundTop != Integer.MIN_VALUE) {
            throw new IllegalArgumentException(title + " is not in open space");
        }
        return new Scene(title + ", all flying at " + speed.length() + " m/s", table, config, bodies.stream()
                .map(body -> new LabBody(body.name(), body.kind(), body.hull(), body.motion().moving(
                        body.motion().velocity().plus(speed)), body.struts())).toList(),
                meetings, ground, groundTop, outside, steps);
    }

    /** The same scene, with everything in it turned about the origin. It must be in open space. */
    public Scene turned(Rotation by) {
        if (groundTop != Integer.MIN_VALUE || !outside.isEmpty()) {
            throw new IllegalArgumentException(title + " is not in open space");
        }
        return new Scene(title + ", turned", table, config, bodies.stream().map(body -> {
            BodyMotion motion = body.motion();
            return new LabBody(body.name(), body.kind(), body.hull(), new BodyMotion(WorldPoint.ORIGIN.plus(
                    Turn.turned(by, motion.pivot().minus(WorldPoint.ORIGIN))), Turn.turned(by, motion.rotation()),
                    Turn.turned(by, motion.velocity()), Turn.turned(by, motion.spin())), body.struts());
        }).toList(), meetings.stream().map(meeting -> new Meeting(meeting.first(), meeting.second(),
                Turn.turned(by, meeting.along()))).toList(), ground, groundTop, outside, steps);
    }

    /**
     * Several crashes in one region, the first where it was and each of the others a kilometre and a half further along
     * x. Their bodies get the number of their scene in front of their names. All of them must be in open space.
     */
    public static Scene together(String title, List<Scene> scenes) {
        List<LabBody> bodies = new ArrayList<>();
        List<Meeting> meetings = new ArrayList<>();
        int steps = 0;
        for (int index = 0; index < scenes.size(); index++) {
            Scene one = scenes.get(index).renamed(index + ":", new WorldVector(1500.0 * index, 0, 0));
            if (one.groundTop() != Integer.MIN_VALUE || !one.outside().isEmpty()) {
                throw new IllegalArgumentException(one.title() + " is not in open space");
            }
            bodies.addAll(one.bodies());
            meetings.addAll(one.meetings());
            steps = Math.max(steps, one.steps());
        }
        return inSpace(title, scenes.get(0).table(), bodies, meetings, steps);
    }
}
