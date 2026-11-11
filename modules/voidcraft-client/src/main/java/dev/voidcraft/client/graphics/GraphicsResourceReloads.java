package dev.voidcraft.client.graphics;

/** Render-thread-owned status of a bounded group of replaceable GPU resources. */
public final class GraphicsResourceReloads {
    public enum Status { IDLE, READY, PENDING, FAILED }

    private long active;
    private long pending;
    private long failed;

    /** Requests replacement of the resources that currently exist. */
    public void changed() {
        pending |= active;
        failed &= ~active;
    }

    /** Records a resource that has applied the current setting. */
    public void applied(int index) {
        long bit = bit(index);
        active |= bit;
        pending &= ~bit;
        failed &= ~bit;
    }

    /** Records a failed attempt, including an initial allocation. */
    public void failed(int index) {
        long bit = bit(index);
        active |= bit;
        pending &= ~bit;
        failed |= bit;
    }

    /** Forgets a resource when it is no longer active. */
    public void removed(int index) {
        long bit = bit(index);
        active &= ~bit;
        pending &= ~bit;
        failed &= ~bit;
    }

    public Status status() {
        if (failed != 0) return Status.FAILED;
        if (pending != 0) return Status.PENDING;
        return active == 0 ? Status.IDLE : Status.READY;
    }

    private static long bit(int index) {
        if (index < 0 || index >= Long.SIZE) throw new IllegalArgumentException("invalid resource index");
        return 1L << index;
    }
}
