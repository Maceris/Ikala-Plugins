package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** Rewriting one YAML scalar in a file's text, keeping the rest as written. */
class RenamesYamlTest {
    @Test
    void yamlScalarsAreReplacedInPlace() {
        final String text = "a: 1\r\nshared:\r\n  - '../x.texparams.yml'\r\ntype: subgraph:y\r\n";
        assertEquals(
                "a: 1\r\nshared:\r\n  - '../z.texparams.yml'\r\ntype: subgraph:y\r\n",
                Renames.replaceYaml(text, "", "../x.texparams.yml", "../z.texparams.yml"));
        assertEquals(
                "a: 1\r\nshared:\r\n  - '../x.texparams.yml'\r\ntype: subgraph:w\r\n",
                Renames.replaceYaml(text, "type", "subgraph:y", "subgraph:w"));
        assertNull(Renames.replaceYaml(text, "type", "subgraph:q", "subgraph:w"));
        assertNotNull(Renames.replaceYaml(text, "a", "1", "2"));
    }
}
