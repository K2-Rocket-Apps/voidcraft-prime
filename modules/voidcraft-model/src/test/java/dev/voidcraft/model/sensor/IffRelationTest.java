package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #216: the four relations are exactly the {@code IFF_RELATION} field's own coarse scale, in order. */
class IffRelationTest {

    @Test
    @DisplayName("one relation per bucket of the field's own coarse scale, and nothing more")
    void oneRelationPerBucket() {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(KnowledgeField.IFF_RELATION);
        assertEquals(row.coarseScale(), IffRelation.values().length);
        for (IffRelation relation : IffRelation.values()) {
            DisclosedValue.Bucket bucket = relation.bucket();
            DisclosureMatrix.requireCompatible(KnowledgeField.IFF_RELATION, DisclosurePrecision.COARSE, bucket);
            assertEquals(relation, IffRelation.of(bucket).orElseThrow());
        }
        assertEquals(IffRelation.HOSTILE, IffRelation.of(new DisclosedValue.Bucket(0, 4)).orElseThrow());
        assertEquals(IffRelation.FRIENDLY, IffRelation.of(new DisclosedValue.Bucket(3, 4)).orElseThrow());
    }

    @Test
    @DisplayName("a bucket on any other scale is read as unknown, never guessed onto the four")
    void anotherScaleIsUnknown() {
        assertTrue(IffRelation.of(new DisclosedValue.Bucket(1, 16)).isEmpty());
        assertTrue(IffRelation.of(new DisclosedValue.Bucket(1, 2)).isEmpty());
    }
}
