package dev.voidcraft.adapter.fabric.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.sensor.ScienceReportPacket;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.station.CommandDomain;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ScienceReportPacketTest {

    @Test
    void aReportWithContactsProgressASolutionALockAndAPointDefenseArrayRoundTrips() {
        ScienceProjection sent = new ScienceProjection(
                new KnowledgeProjection(3L, List.of(contact(1L))),
                List.of(new ScanProgressProjection(
                        new ContactToken(1L), ScanTier.BASIC, ScanTier.DEEP, 250, 3, 5)),
                Optional.of(new TargetSolutionProjection(
                        new ContactToken(1L), ScanTier.DEEP, 880, 12,
                        OptionalInt.of(2), Optional.of(SubsystemClass.WEAPON), false)),
                List.of(new LockProjection(
                        new ContactToken(1L), LockState.DEGRADED, LockCause.INTERFERENCE, 480, 1000,
                        InterferenceBand.SEVERE)),
                InterferenceBand.SEVERE,
                Optional.of(new PointDefenseProjection(1, 3, 2)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        ScienceReportPacket.write(buf, sent);
        int encodedBytes = buf.readableBytes();

        assertTrue(encodedBytes <= ScienceReportPacket.MAX_ENCODED_BYTES);
        ScienceProjection received = ScienceReportPacket.read(buf);
        assertEquals(sent, received);
        assertEquals(new PointDefenseProjection(1, 3, 2), received.pointDefense().orElseThrow());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void aReportWhoseOnlyContentIsThePointDefenseArrayRoundTrips() {
        ScienceProjection sent = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE,
                Optional.of(new PointDefenseProjection(0, 0, 4)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        ScienceReportPacket.write(buf, sent);

        assertEquals(sent, ScienceReportPacket.read(buf));
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void anEmptyReportRoundTrips() {
        ScienceProjection sent = new ScienceProjection(
                KnowledgeProjection.empty(), List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE,
                Optional.empty());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        ScienceReportPacket.write(buf, sent);

        assertEquals(sent, ScienceReportPacket.read(buf));
    }

    @Test
    void aPacketClaimingMoreBytesThanTheBudgetIsRefused() {
        FriendlyByteBuf oversized = new FriendlyByteBuf(Unpooled.buffer());
        oversized.writeByteArray(new byte[ScienceReportPacket.MAX_ENCODED_BYTES + 1]);
        assertThrows(RuntimeException.class, () -> ScienceReportPacket.read(oversized));
    }

    private static ContactProjection contact(long token) {
        return new ContactProjection(
                new ContactToken(token),
                ContactState.TRACKED,
                ScanTier.BASIC,
                new Confidence(700),
                40,
                Provenance.OWN_SENSORS,
                Set.of(CommandDomain.SENSORS),
                List.of(new DisclosedField(
                        KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT)));
    }
}
