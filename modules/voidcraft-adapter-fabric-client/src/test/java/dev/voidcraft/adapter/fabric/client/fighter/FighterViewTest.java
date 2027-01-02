package dev.voidcraft.adapter.fabric.client.fighter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FighterViewTest {

    @Test
    @DisplayName("the game's yaw, pitch and roll give back the way the pilot aims and which way is up, at any attitude")
    void theCameraIsTheAim() {
        Random random = new Random(3);
        for (int i = 0; i < 2_000; i++) {
            Rotation aim = FighterMath.turned(FighterMath.turned(Rotation.IDENTITY, random.nextDouble() * 6 - 3,
                    random.nextDouble() * 6 - 3, 0), 0, 0, random.nextDouble() * 6 - 3);
            ChaseCamera.Pose pose = FighterView.pose(new WorldPoint(1, 2, 3), aim, 0);
            double yaw = Math.toRadians(pose.yaw());
            double pitch = Math.toRadians(pose.pitch());
            double roll = Math.toRadians(pose.roll());
            WorldVector ahead = new WorldVector(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch),
                    Math.cos(yaw) * Math.cos(pitch));
            WorldVector level = new WorldVector(Math.cos(yaw), 0, Math.sin(yaw));
            WorldVector left = level.scaled(Math.cos(roll)).plus(ahead.cross(level).scaled(Math.sin(roll)));
            assertEquals(0, ahead.minus(aim.rotate(FighterMath.NOSE)).length(), 1e-3);
            assertEquals(0, left.minus(aim.rotate(FighterMath.LEFT)).length(), 1e-3);
        }
    }
}
