package com.ikalagaming.characters.gltf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

/** Tests reading the URIs a glTF file names. */
class TestGltfUris {

    /**
     * Percent escapes are decoded, as UTF-8, and plus signs are kept as they are.
     *
     * @param uri The URI as the file names it.
     * @param decoded What it decodes to.
     * @throws IOException If it can't be decoded.
     */
    @ParameterizedTest
    @CsvSource({
        "a%20b+c.bin, a b+c.bin",
        "textures/caf%C3%A9.png, textures/café.png",
        "plain.bin, plain.bin",
        "%2E%2E/x.bin, ../x.bin"
    })
    void decodesPercentEscapesButKeepsPlusSigns(String uri, String decoded) throws IOException {
        assertEquals(decoded, GltfFile.percentDecode(uri), uri);
    }

    /**
     * A broken escape is refused.
     *
     * @param uri The URI as the file names it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"a%2", "a%zz.bin"})
    void rejectsBrokenEscapes(String uri) {
        assertThrows(IOException.class, () -> GltfFile.percentDecode(uri), uri);
    }
}
