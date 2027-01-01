package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.SectorIndex;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/** Version one of the ship index fields. All lengths and numeric fields are big endian. */
final class ShipHeaderCodec {

    private ShipHeaderCodec() {
    }

    static void write(DataOutput out, ShipHeader h) throws IOException {
        out.writeInt(h.dataVersion());
        out.writeLong(h.id().high());
        out.writeLong(h.id().low());
        out.writeLong(h.number());
        out.writeLong(h.key().value());
        out.writeUTF(h.name());
        var pose = h.pose();
        var region = pose.region();
        out.writeUTF(region.universe());
        out.writeUTF(region.realm());
        out.writeUTF(region.system());
        out.writeInt(region.sector().x());
        out.writeInt(region.sector().y());
        out.writeInt(region.sector().z());
        out.writeUTF(region.world().namespace());
        out.writeUTF(region.world().path());
        for (double value : new double[] {pose.px(), pose.py(), pose.pz(), pose.qx(), pose.qy(), pose.qz(),
                pose.qw(), pose.vx(), pose.vy(), pose.vz(), pose.wx(), pose.wy(), pose.wz()}) {
            out.writeDouble(value);
        }
        var box = h.extent();
        out.writeInt(box.minX());
        out.writeInt(box.minY());
        out.writeInt(box.minZ());
        out.writeInt(box.maxX());
        out.writeInt(box.maxY());
        out.writeInt(box.maxZ());
        out.writeLong(h.highestComponent());
        if (h.aboard().size() > 65535) {
            throw new IOException("too many people listed in a ship header");
        }
        out.writeShort(h.aboard().size());
        for (UUID person : h.aboard()) {
            uuid(out, person);
        }
        out.writeLong(h.owner());
        out.writeLong(h.save());
        out.writeInt(h.incarnation());
        out.writeInt(h.hullVersion());
        out.writeUTF(h.vessel());
        out.writeLong(h.lastMove());
        if (h.transfer().isPresent()) {
            var move = h.transfer().orElseThrow();
            out.writeByte(move.stage() == ShipHeader.Stage.LEAVING ? 1 : 2);
            uuid(out, move.id());
        } else {
            out.writeByte(0);
        }
        out.writeBoolean(h.originalNumber().isPresent());
        if (h.originalNumber().isPresent()) {
            out.writeLong(h.originalNumber().getAsLong());
        }
        out.writeUTF(h.design().orElse(""));
        out.writeUTF(h.feel());
        out.writeUTF(h.build());
        out.writeLong(h.worldTime());
        out.writeDouble(h.massHint());
        out.writeDouble(h.centreHint().x());
        out.writeDouble(h.centreHint().y());
        out.writeDouble(h.centreHint().z());
    }

    static ShipHeader read(DataInput in) throws IOException {
        int dataVersion = in.readInt();
        var id = new ShipId(in.readLong(), in.readLong());
        long number = in.readLong();
        var key = new ShipKey(in.readLong());
        String name = in.readUTF();
        var region = new RegionId(in.readUTF(), in.readUTF(), in.readUTF(),
                new SectorIndex(in.readInt(), in.readInt(), in.readInt()),
                new DimensionKey(in.readUTF(), in.readUTF()));
        var pose = new HullPose(region, in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble());
        var extent = new CellBox(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
        long highest = in.readLong();
        var aboard = new ArrayList<UUID>();
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            var person = uuid(in);
            if (!aboard.isEmpty() && aboard.get(aboard.size() - 1).compareTo(person) >= 0) {
                throw new IOException("unordered ship occupants");
            }
            aboard.add(person);
        }
        long owner = in.readLong();
        long save = in.readLong();
        int incarnation = in.readInt();
        int hullVersion = in.readInt();
        String vessel = in.readUTF();
        long lastMove = in.readLong();
        Optional<ShipHeader.Transfer> transfer = switch (in.readUnsignedByte()) {
            case 0 -> Optional.empty();
            case 1 -> Optional.of(new ShipHeader.Transfer(ShipHeader.Stage.LEAVING, uuid(in)));
            case 2 -> Optional.of(new ShipHeader.Transfer(ShipHeader.Stage.ARRIVING, uuid(in)));
            default -> throw new IOException("unknown ship transfer state");
        };
        OptionalLong original = flag(in) ? OptionalLong.of(in.readLong()) : OptionalLong.empty();
        var design = Optional.of(in.readUTF()).filter(value -> !value.isEmpty());
        return new ShipHeader(dataVersion, id, number, key, name, pose, extent, highest, aboard, owner, save,
                incarnation, hullVersion, vessel, lastMove, transfer, original, design, in.readUTF(), in.readUTF(),
                in.readLong(), in.readDouble(), new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble()));
    }

    static boolean flag(DataInput in) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IOException("invalid ship file flag");
        };
    }

    private static void uuid(DataOutput out, UUID value) throws IOException {
        out.writeLong(value.getMostSignificantBits());
        out.writeLong(value.getLeastSignificantBits());
    }

    private static UUID uuid(DataInput in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }
}
