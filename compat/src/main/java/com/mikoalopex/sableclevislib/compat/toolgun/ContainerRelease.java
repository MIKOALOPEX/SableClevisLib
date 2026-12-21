package com.mikoalopex.sableclevislib.compat.toolgun;

/** A destructive release must submit its entire archive before Toolgun consumes the item. */
public final class ContainerRelease implements AutoCloseable {
    private static final ThreadLocal<ContainerRelease> CURRENT = new ThreadLocal<>();
    private final ContainerRelease previous = CURRENT.get();

    public ContainerRelease() {
        CURRENT.set(this);
    }

    public static boolean active() {
        return CURRENT.get() != null;
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
