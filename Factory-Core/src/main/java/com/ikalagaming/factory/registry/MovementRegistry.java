package com.ikalagaming.factory.registry;

import com.ikalagaming.content.Registry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

/** The movement profiles creatures navigate with, by full name. */
@Slf4j
public class MovementRegistry extends Registry<MovementProfile> {

    /**
     * Register a profile under its own name, which must be a full name not used yet.
     *
     * @param profile The profile.
     * @return Whether it was registered.
     */
    public boolean register(@NonNull MovementProfile profile) {
        if (!profile.name().matches(RegistryConstants.FULLY_QUALIFIED_NAME_FORMAT)) {
            log.warn("Movement profile name {} isn't a full name", profile.name());
            return false;
        }
        if (definitions.containsKey(profile.name())) {
            log.warn("Movement profile {} is already defined", profile.name());
            return false;
        }
        definitions.put(profile.name(), profile);
        return true;
    }
}
