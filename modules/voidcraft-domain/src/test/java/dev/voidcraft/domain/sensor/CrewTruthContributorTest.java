package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CrewTruthContributorTest {

    @Test
    void sixRegionsAlongTheLongerAxisInThirdsAndHalves() {
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(29, 9, 9));
        List<ModelPoint> aboard = List.of(new ModelPoint(1, 1, 5), new ModelPoint(2, 8, 5),
                new ModelPoint(15, 2, 1), new ModelPoint(29.5, 9.5, 9), new ModelPoint(28, 9, 9));
        assertArrayEquals(new long[] {1, 1, 1, 0, 0, 2}, CrewTruthContributor.regions(aboard, box));
        BlockRegion tall = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 9, 29));
        assertArrayEquals(new long[] {0, 0, 0, 0, 1, 0},
                CrewTruthContributor.regions(List.of(new ModelPoint(0, 0, 25)), tall), "along z when z is longer");
    }

    @Test
    void presenceFromAClassificationScanAndCountsOnlyFromADeepOne() {
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(29, 9, 9));
        CrewTruthContributor contributor = new CrewTruthContributor(
                ship -> List.of(new ModelPoint(1, 1, 5), new ModelPoint(20, 8, 5)), ship -> Optional.of(box));
        ShipKey ship = new ShipKey(4);
        ShipTruth basic = truth(contributor, ship, ScanTier.BASIC);
        assertFalse(basic.scalars().containsKey(KnowledgeField.LIFE_SIGNS_PRESENT));
        ShipTruth better = truth(contributor, ship, ScanTier.BETTER);
        assertEquals(1, better.scalars().get(KnowledgeField.LIFE_SIGNS_PRESENT).size());
        assertFalse(better.scalars().containsKey(KnowledgeField.CREW_COUNT));
        ShipTruth deep = truth(contributor, ship, ScanTier.DEEP);
        assertEquals(2, deep.scalars().get(KnowledgeField.CREW_COUNT).get(0).value());
        assertEquals(6, deep.scalars().get(KnowledgeField.LIFE_SIGN_REGIONS).size());
        ShipTruth empty = truth(new CrewTruthContributor(any -> List.of(), any -> Optional.of(box)), ship,
                ScanTier.DEEP);
        assertFalse(empty.scalars().containsKey(KnowledgeField.LIFE_SIGNS_PRESENT), "an empty ship shows none");
    }

    private static ShipTruth truth(CrewTruthContributor contributor, ShipKey ship, ScanTier tier) {
        ShipTruth.Builder builder = ShipTruth.of(ship, new WorldPoint(0, 0, 0), new WorldVector(0, 0, 0), 30);
        contributor.contribute(ship, tier, builder);
        return builder.build();
    }
}
