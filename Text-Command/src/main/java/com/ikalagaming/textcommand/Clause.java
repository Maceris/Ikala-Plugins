package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * One thing to do as it was said, before anyone looked what the names could be.
 *
 * @param verb How it was said.
 * @param parts The names by the part of the sentence they are.
 * @param said Where the verb was typed, in as many pieces as it has.
 * @param count How many objects, if that was said apart from their name, or 0.
 */
record Clause(
        @NonNull Verb verb,
        @NonNull Map<String, List<Phrase>> parts,
        @NonNull List<Explanation.Span> said,
        int count) {}
