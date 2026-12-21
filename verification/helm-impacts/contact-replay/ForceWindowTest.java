package dev.voidcraft.adapter.vs.contact;

import java.util.List;
import org.joml.Vector3d;

final class ForceWindowTest {
    static final class Body implements ForceWindow.Body {
        final ForceWindow.Slot slot = new ForceWindow.Slot();
        int drains;
        boolean clean = true;
        RuntimeException broken;
        public ForceWindow.Slot contactSlot() { return slot; }
        public boolean queueEmpty() { return clean; }
        public void drainReaction() {
            if (slot.armed()) throw new AssertionError("recursive response");
            if (broken != null) throw broken;
            drains++;
            slot.drained();
        }
        void sample(double y) {
            slot.capture(List.of(new Vector3d(0,y,0)), List.of(), List.of(), List.of(), List.of(), List.of());
            slot.drained();
        }
    }

    private static void exceptionDuringHandoff() {
        for (int phase = 0; phase <= 4; phase++) {
            int failure = phase;
            var error = new IllegalStateException("host");
            var a = new Body();
            var b = new Body();
            int[] rejects = {0}, observations = {0};
            if (phase == 2) a.broken = error;
            if (phase == 3) b.broken = error;
            var window = ForceWindow.arm(a, b, () -> {
                if (failure == 0) throw error;
                return true;
            }, (l,r) -> {
                if (failure == 1) throw error;
                return true;
            }, () -> rejects[0]++, () -> {
                if (failure == 4) throw error;
                observations[0]++;
            });
            a.sample(1);
            try {
                b.sample(2);
                throw new AssertionError("masked host failure");
            } catch (IllegalStateException expected) {
                if (expected != error) throw expected;
            }
            window.cancel();
            if (rejects[0] != 1 || observations[0] != 0 || a.slot.armed() || b.slot.armed()
                    || a.drains != (phase >= 3 ? 1 : 0) || b.drains != (phase == 4 ? 1 : 0))
                throw new AssertionError("stale dispatch after host failure " + phase);
        }
    }

    public static void main(String[] args) {
        exceptionDuringHandoff();
        var a = new Body();
        var b = new Body();
        var c = new Body();
        int[] solved = {0}, failed = {0};
        Runnable reject = () -> failed[0]++;
        var pair = ForceWindow.arm(a,b, () -> true, (left,right) -> {
            if (left.force().y != 3 || right.force().y != 4) throw new AssertionError("reversed");
            solved[0]++;
            return true;
        }, reject);
        if (pair == null || ForceWindow.arm(a,c,()->true,(l,r)->true,reject) != null || c.slot.armed())
            throw new AssertionError("claimed shared body");
        b.sample(4);
        c.sample(5);
        if (solved[0] != 0 || b.drains != 0) throw new AssertionError("premature");
        a.sample(3);
        a.sample(3);
        pair.cancel();
        if (failed[0] != 0 || solved[0] != 1 || a.drains != 1 || b.drains != 1 || c.drains != 0)
            throw new AssertionError("wrong submissions");
        for (int n = 0; n < 6; n++) {
            int k = n;
            var token = ForceWindow.arm(a,b, () -> k != 0, (l,r) -> {
                if (k != 4) throw new AssertionError("unverified body");
                return false;
            }, reject);
            if (token == null) throw new AssertionError("stale registration");
            a.sample(1);
            switch (k) {
                case 1 -> token.cancel();
                case 2 -> a.sample(1);
                case 3 -> a.clean = false;
                case 5 -> b.slot.capture(List.of(), List.of(), List.of(new Vector3d(1)), List.of(), List.of(), List.of());
            }
            b.sample(2);
            a.clean = true;
            token.cancel();
            if (failed[0] != k+1 || a.drains != 1 || b.drains != 1 || a.slot.armed() || b.slot.armed())
                throw new AssertionError("stale, repeated or refused " + k);
        }
        if (ForceWindow.arm(a,null,()->true,(l,r)->r==null,reject) == null) throw new AssertionError();
        a.sample(5);
        if (a.drains != 2 || b.drains != 1 || failed[0] != 6) throw new AssertionError("terrain dispatch");
    }
}
