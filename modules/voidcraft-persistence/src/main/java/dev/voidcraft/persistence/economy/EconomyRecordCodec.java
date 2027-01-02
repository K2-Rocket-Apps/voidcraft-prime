package dev.voidcraft.persistence.economy;

import dev.voidcraft.domain.economy.EconomyRecord;
import dev.voidcraft.domain.economy.EconomyRecord.Abort;
import dev.voidcraft.domain.economy.EconomyRecord.Action;
import dev.voidcraft.domain.economy.EconomyRecord.Adjust;
import dev.voidcraft.domain.economy.EconomyRecord.Begin;
import dev.voidcraft.domain.economy.EconomyRecord.Buy;
import dev.voidcraft.domain.economy.EconomyRecord.Commit;
import dev.voidcraft.domain.economy.EconomyRecord.Expire;
import dev.voidcraft.domain.economy.EconomyRecord.ListItem;
import dev.voidcraft.domain.economy.EconomyRecord.Reclaim;
import dev.voidcraft.domain.economy.EconomyRecord.SaleLine;
import dev.voidcraft.domain.economy.EconomyRecord.Sell;
import dev.voidcraft.model.economy.ItemBlob;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * One record to one line: an eight-digit CRC32 of the rest, a tab, then tab-separated fields. Free text (keys,
 * reasons, item ids and NBT) is base64url so no tab or newline in it can split a line.
 */
final class EconomyRecordCodec {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private EconomyRecordCodec() {
    }

    static String encode(EconomyRecord record) {
        List<String> f = new ArrayList<>();
        if (record instanceof Begin begin) {
            f.add("B");
            f.add(begin.tx().toString());
            f.add(text(begin.key()));
            f.add(begin.player().toString());
            f.add(Long.toString(begin.seq()));
            f.add(Long.toString(begin.at()));
            action(begin.action(), f);
        } else if (record instanceof Commit commit) {
            f.add("C");
            f.add(commit.tx().toString());
            f.add(Long.toString(commit.at()));
        } else if (record instanceof Abort abort) {
            f.add("A");
            f.add(abort.tx().toString());
            f.add(text(abort.reason()));
            f.add(Long.toString(abort.at()));
        } else if (record instanceof Expire expire) {
            f.add("E");
            f.add(Long.toString(expire.listing()));
            f.add(Long.toString(expire.at()));
        } else if (record instanceof Adjust adjust) {
            f.add("J");
            f.add(adjust.tx().toString());
            f.add(text(adjust.key()));
            f.add(adjust.player().toString());
            f.add(Long.toString(adjust.deltaCents()));
            f.add(text(adjust.actor()));
            f.add(text(adjust.reason()));
            f.add(Long.toString(adjust.at()));
        } else {
            throw new IllegalArgumentException("unknown record " + record);
        }
        String body = String.join("\t", f);
        return crc(body) + "\t" + body;
    }

    private static void action(Action action, List<String> f) {
        if (action instanceof Sell sell) {
            f.add("S");
            f.add(Integer.toString(sell.lines().size()));
            for (SaleLine line : sell.lines()) {
                f.add(text(line.itemId()));
                f.add(Integer.toString(line.count()));
                f.add(Long.toString(line.fullCents()));
                f.add(Long.toString(line.paidCents()));
            }
        } else if (action instanceof ListItem list) {
            f.add("L");
            f.add(Long.toString(list.listing()));
            f.add(text(list.item().itemId()));
            f.add(Integer.toString(list.item().count()));
            f.add(text(list.item().nbt()));
            f.add(Long.toString(list.priceCents()));
            f.add(Long.toString(list.expiresAt()));
        } else if (action instanceof Buy buy) {
            f.add("Y");
            f.add(Long.toString(buy.listing()));
            f.add(buy.seller().toString());
            f.add(Long.toString(buy.priceCents()));
        } else if (action instanceof Reclaim reclaim) {
            f.add("R");
            f.add(Long.toString(reclaim.listing()));
        } else {
            throw new IllegalArgumentException("unknown action " + action);
        }
    }

    /**
     * @param line one line, without its newline
     * @return the record
     * @throws IllegalArgumentException when its checksum or fields are wrong
     */
    static EconomyRecord decode(String line) {
        int tab = line.indexOf('\t');
        if (tab != 8) {
            throw new IllegalArgumentException("no checksum");
        }
        String body = line.substring(tab + 1);
        if (!crc(body).equals(line.substring(0, tab))) {
            throw new IllegalArgumentException("checksum mismatch");
        }
        Fields f = new Fields(body.split("\t", -1));
        EconomyRecord record = switch (f.next()) {
            case "B" -> {
                UUID tx = f.uuid();
                String key = f.text();
                UUID player = f.uuid();
                long seq = f.number();
                long at = f.number();
                yield new Begin(tx, key, player, seq, action(f), at);
            }
            case "C" -> new Commit(f.uuid(), f.number());
            case "A" -> new Abort(f.uuid(), f.text(), f.number());
            case "E" -> new Expire(f.number(), f.number());
            case "J" -> new Adjust(f.uuid(), f.text(), f.uuid(), f.number(), f.text(), f.text(), f.number());
            default -> throw new IllegalArgumentException("unknown record kind");
        };
        f.end();
        return record;
    }

    private static Action action(Fields f) {
        return switch (f.next()) {
            case "S" -> {
                int lines = (int) f.number();
                if (lines < 0 || lines > 10_000) {
                    throw new IllegalArgumentException("a sale of " + lines + " lines");
                }
                List<SaleLine> sale = new ArrayList<>(lines);
                for (int i = 0; i < lines; i++) {
                    sale.add(new SaleLine(f.text(), (int) f.number(), f.number(), f.number()));
                }
                yield new Sell(sale);
            }
            case "L" -> new ListItem(f.number(), new ItemBlob(f.text(), (int) f.number(), f.text()), f.number(),
                    f.number());
            case "Y" -> new Buy(f.number(), f.uuid(), f.number());
            case "R" -> new Reclaim(f.number());
            default -> throw new IllegalArgumentException("unknown action");
        };
    }

    static String crc(String body) {
        CRC32 crc = new CRC32();
        crc.update(body.getBytes(StandardCharsets.UTF_8));
        return String.format(Locale.ROOT, "%08x", crc.getValue());
    }

    private static String text(String value) {
        return ENCODER.encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class Fields {
        private final String[] fields;
        private int at;

        Fields(String[] fields) {
            this.fields = fields;
        }

        String next() {
            if (at >= fields.length) {
                throw new IllegalArgumentException("too few fields");
            }
            return fields[at++];
        }

        String text() {
            return new String(DECODER.decode(next()), StandardCharsets.UTF_8);
        }

        long number() {
            return Long.parseLong(next());
        }

        UUID uuid() {
            return UUID.fromString(next());
        }

        void end() {
            if (at != fields.length) {
                throw new IllegalArgumentException("too many fields");
            }
        }
    }
}
