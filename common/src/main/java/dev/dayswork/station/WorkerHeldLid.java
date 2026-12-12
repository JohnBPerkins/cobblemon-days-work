package dev.dayswork.station;

/**
 * What ContainerOpenersCounterMixin (a chest's or barrel's count) and ShulkerBoxBlockEntityMixin (a
 * shulker box counts its own) add to vanilla's count of who has a container open: a worker holding
 * it open for a while. Use {@link ChestHelper#holdOpen}. Implemented by Mixin, never by a lambda.
 */
@SuppressWarnings("PMD.ImplicitFunctionalInterface")
public interface WorkerHeldLid {
    /** Count a worker as having this container open until this game time. */
    void dayswork$holdOpenUntil(long gameTime);
}
