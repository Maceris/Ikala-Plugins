package com.ikalagaming.factory.registry;

import com.ikalagaming.content.Registry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.factory.world.CreatureKind;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

/** The kinds of creatures, by full name. */
@Slf4j
public class CreatureRegistry extends Registry<CreatureKind> {

    /**
     * Register a kind under its own name, which must be a full name not used yet.
     *
     * @param kind The kind.
     * @return Whether it was registered.
     */
    public boolean register(@NonNull CreatureKind kind) {
        if (!kind.name().matches(RegistryConstants.FULLY_QUALIFIED_NAME_FORMAT)) {
            log.warn("Creature kind name {} isn't a full name", kind.name());
            return false;
        }
        if (definitions.containsKey(kind.name())) {
            log.warn("Creature kind {} is already defined", kind.name());
            return false;
        }
        definitions.put(kind.name(), kind);
        return true;
    }
}
