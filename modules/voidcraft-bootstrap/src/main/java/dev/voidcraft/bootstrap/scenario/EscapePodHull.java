package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;

/**
 * The escape pod (ADR-0076): a light-class capsule with a life-support unit, a light reactor core
 * to run it, and a beacon on its roof, and nothing else. It has no engines, no Helm and no hatch:
 * once launched it drifts, and in a dimension with gravity it falls and comes to rest on whatever
 * is below it.
 *
 * <p>Coordinates are relative to the assembler plate's centre, {@code +Z} the bow. The capsule is
 * three wide and four long on the plate's centre; every other plate cell is taken off after the pod
 * is built ({@link HangarCraft#trimsPlate()}), so what flies is the capsule and not the plate.
 */
public final class EscapePodHull {

    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    static final BlockTypeId CORE = GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.LIGHT);
    static final BlockTypeId LIFE_SUPPORT_UNIT =
            GradedBlocks.variant(AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK, ComponentGrade.LIGHT);
    /** The pod's locator light: a vanilla beacon, which lights the capsule and is seen from far off. */
    static final BlockTypeId BEACON = new BlockTypeId("minecraft", "beacon");

    public static final BlockCell REACTOR = new BlockCell(1, 0, 0);
    public static final BlockCell LIFE_SUPPORT = new BlockCell(0, 1, 1);
    public static final BlockCell LOCATOR = new BlockCell(0, 4, 0);

    private EscapePodHull() {
    }

    /** @return what discovery must author before the pod counts as built */
    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(List.of(), PowerTypes.GENERATOR, 1, AtmosphereTypes.LIFE_SUPPORT, 1);
    }

    /**
     * The pod's blocks.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint blueprint() {
        Blueprint pod = new Blueprint();
        pod.fill(new BlockCell(-1, 0, -1), new BlockCell(1, 0, 2), PLATING);
        pod.fill(new BlockCell(-1, 1, -1), new BlockCell(-1, 2, 2), PLATING);
        pod.fill(new BlockCell(1, 1, -1), new BlockCell(1, 2, 2), PLATING);
        pod.fill(new BlockCell(0, 1, -1), new BlockCell(0, 2, -1), PLATING);
        pod.fill(new BlockCell(0, 1, 2), new BlockCell(0, 2, 2), PLATING);
        pod.fill(new BlockCell(-1, 3, -1), new BlockCell(1, 3, 2), PLATING);
        pod.set(new BlockCell(-1, 2, 0), WINDOW);
        pod.set(new BlockCell(1, 2, 0), WINDOW);
        pod.set(new BlockCell(0, 2, 2), WINDOW);
        // The reactor beside the conduit that runs under the standing cell and the life support.
        pod.set(new BlockCell(0, 0, 0), PowerTypes.CONDUIT_BLOCK);
        pod.set(new BlockCell(0, 0, 1), PowerTypes.CONDUIT_BLOCK);
        pod.set(REACTOR, CORE);
        pod.set(LIFE_SUPPORT, LIFE_SUPPORT_UNIT);
        pod.set(LOCATOR, BEACON);
        return pod;
    }
}
