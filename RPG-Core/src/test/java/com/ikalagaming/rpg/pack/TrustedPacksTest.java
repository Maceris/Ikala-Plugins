package com.ikalagaming.rpg.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Finds the packs one has to be asked about before their scripts run. */
class TrustedPacksTest {

    @TempDir private Path folder;
    private Path shipped;
    private Path home;
    private Path file;

    @BeforeEach
    void write() throws IOException {
        shipped = folder.resolve("install/packs");
        home = folder.resolve("home/packs");
        file = folder.resolve("home/state/trusted.txt");
        pack(shipped.resolve("rules"), "{ id: rules, kind: ruleset, version: 1.0.0 }", true);
        pack(
                home.resolve("trip"),
                "{ id: trip, kind: campaign, version: 1.0.0, start: { map: field, area: edge }, needs: { rules: \"1.0\" } }",
                true);
        pack(home.resolve("plain"), "{ id: plain, kind: ruleset, version: 1.0.0 }", false);
    }

    private static void pack(Path at, String manifest, boolean hasScripts) throws IOException {
        Files.createDirectories(hasScripts ? at.resolve(TrustedPacks.SCRIPTS_FOLDER) : at);
        Files.writeString(at.resolve(PackManifest.FILE_NAME), manifest);
    }

    private List<String> unknown(String campaign) throws PackException {
        final PackLibrary library = PackLibrary.find(List.of(shipped, home));
        return new TrustedPacks(file, home)
                .unknown(PackSet.resolve(library, List.of(campaign))).stream()
                        .map(PackManifest::id)
                        .toList();
    }

    @Test
    void onlyThePlayersOwnPacksWithScriptsAreAskedAbout() throws PackException {
        assertEquals(List.of("trip"), unknown("trip"));
        assertEquals(List.of(), unknown("plain"));
    }

    @Test
    void whatWasAllowedIsRemembered() throws PackException {
        new TrustedPacks(file, home).allow(List.of("other"));
        assertEquals(List.of("trip"), unknown("trip"));
        new TrustedPacks(file, home).allow(List.of("trip"));
        assertEquals(List.of(), unknown("trip"));
    }
}
