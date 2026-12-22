package com.store.inventory;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Implemented by a module that owns stock quantities in an external system (e.g. Manager.io as stock master).
 * Products it manages cannot be adjusted locally, because the next sync would overwrite the change.
 */
public interface StockAuthority {
    /** Name of the external system shown to staff, e.g. "Manager.io". */
    String systemName();

    /** The subset of the given products whose on-hand stock is owned by the external system. */
    Set<UUID> managedProducts(Collection<UUID> productIds);
}
