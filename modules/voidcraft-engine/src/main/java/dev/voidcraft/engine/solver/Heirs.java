package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Hands on to the pieces of a body what was remembered of her contacts. A piece goes on with the contact the body had:
 * the same rule and the same crash. A hook goes with the block it is in, and so does a mark.
 */
final class Heirs {

    private final GroupStep group;
    private final ContactBook book;
    private final Map<Mover, List<EngineBody>> pieces = new HashMap<>();

    private Heirs(GroupStep group, ContactBook book) {
        this.group = group;
        this.book = book;
        for (Breakup.Piece piece : group.pieces()) {
            pieces.computeIfAbsent(piece.parent, missing -> new ArrayList<>()).add(piece.body);
        }
    }

    /** Call it when every piece has its number, and before the contacts of the group are kept. */
    static void handOn(GroupStep group, ContactBook book) {
        if (!group.pieces().isEmpty()) {
            Heirs heirs = new Heirs(group, book);
            for (Touching pair : group.pairs) {
                if (pair.contact != null) {
                    heirs.handOn(pair);
                }
            }
            for (Breakup.Piece piece : group.pieces()) {
                group.marks.handOn(piece.parent.number(), piece.body.id().value(), piece::has);
            }
        }
    }

    /** Which piece of a body has a block, from 1, or 0 for the body itself. */
    private int owner(Mover mover, int x, int y, int z) {
        List<EngineBody> own = pieces.getOrDefault(mover, List.of());
        for (int at = 0; at < own.size(); at++) {
            if (own.get(at).materialAt(x, y, z) != 0) {
                return at + 1;
            }
        }
        return 0;
    }

    private int owner(Mover mover, BlockCell cell) {
        return cell == null ? 0 : owner(mover, cell.x(), cell.y(), cell.z());
    }

    private void handOn(Touching pair) {
        int firsts = pieces.getOrDefault(pair.first(), List.of()).size() + 1;
        int seconds = pieces.getOrDefault(pair.second(), List.of()).size() + 1;
        if (firsts * seconds == 1) {
            return;
        }
        boolean[][] touch = new boolean[firsts][seconds];
        for (int at = 0; at < pair.count; at++) {
            int[] c = pair.cells;
            int i = 6 * at;
            int one = owner(pair.one, c[i], c[i + 1], c[i + 2]);
            int other = owner(pair.other, c[i + 3], c[i + 4], c[i + 5]);
            touch[pair.oneIsFirst ? one : other][pair.oneIsFirst ? other : one] = true;
        }
        for (int first = 0; first < firsts; first++) {
            for (int second = 0; second < seconds; second++) {
                if (first + second > 0) {
                    handOn(pair, first, second, touch[first][second]);
                }
            }
        }
        pair.contact.hooks.removeIf(hook -> owner(pair.first(), hook.first) + owner(pair.second(), hook.second) > 0);
        pair.contact.waiting.removeIf(block -> owner(block.first() ? pair.first() : pair.second(), block.cell()) > 0);
    }

    private void handOn(Touching pair, int first, int second, boolean touches) {
        List<Hook> hooks = new ArrayList<>();
        for (Hook hook : pair.contact.hooks) {
            if (owner(pair.first(), hook.first) == first && owner(pair.second(), hook.second) == second) {
                hooks.add(hook);
            }
        }
        // A block that waits goes with the piece it is in, and what broke it is still the rest of the other body.
        List<LiveContact.Waiting> waiting = pair.contact.waiting.stream().filter(block -> block.first()
                ? second == 0 && owner(pair.first(), block.cell()) == first
                : first == 0 && owner(pair.second(), block.cell()) == second).toList();
        long one = number(pair.first(), first);
        long other = number(pair.second(), second);
        ContactId id = book.next(one, other);
        LiveContact contact = pair.contact.of(id, id.first().value() != one, hooks, waiting);
        contact.quiet = touches || contact.hooked() || !waiting.isEmpty() ? 0 : pair.touched ? 1 : contact.quiet + 1;
        if (contact.quiet <= LiveContact.APART) {
            book.keep(contact);
        }
    }

    private long number(Mover mover, int piece) {
        return piece == 0 ? mover.number() : pieces.get(mover).get(piece - 1).id().value();
    }
}
