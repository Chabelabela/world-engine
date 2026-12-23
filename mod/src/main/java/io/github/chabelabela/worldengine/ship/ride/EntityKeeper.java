package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.world.entity.Entity;

/**
 * A level's entities, by {@code PersistentEntitySectionManagerMixin}. Vanilla hides whoever gets to a chunk that isn't
 * ready, but for players. A fast ship gets there before its chunks do, so it is with everyone aboard as with players.
 */
public interface EntityKeeper {
    /** From now on {@code entity} is shown and ticks wherever it is. */
    void worldengine$keep(Entity entity);

    /** {@code entity} is again shown and ticked only where its chunk is. */
    void worldengine$letGo(Entity entity);

    /** Whether {@code entity} is kept now. */
    static boolean keeps(Entity entity) {
        Riding riding = Riding.of(entity);
        return riding != null && riding.kept;
    }

    /** Marks {@code entity}; only for the level's entities themselves, which must do the rest. True if that is new. */
    static boolean mark(Entity entity, boolean kept) {
        if (keeps(entity) == kept) {
            return false;
        }
        Riding.make(entity).kept = kept;
        return true;
    }
}
