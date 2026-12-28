package com.ikalagaming.textcommand;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Finds every way one text can be read, by trying all words at all places. Those that make a whole
 * sentence are the right ones, so nothing has to know beforehand where words end.
 */
@RequiredArgsConstructor
final class SentenceMatcher {

    /** How deep places can be in each other, like the mug on the table in the kitchen. */
    private static final int DEEPEST = 2;

    /** How many steps to try before giving up, so that nobody can type something that hangs. */
    private static final int MOST_STEPS = 200_000;

    /** How much worse a sentence is without an object. */
    private static final int NO_OBJECT = 3;

    /** What stands for the noun where any thing will do. No noun is added as nothing. */
    private static final String ANYTHING = "";

    /** The language. */
    @NonNull private final Language language;

    /** The text. */
    @NonNull private final Evened text;

    /** The names without places found so far, by where they start. */
    private final Map<Integer, List<Match<Phrase>>> simple = new HashMap<>();

    /** The names found so far, by where they start and how deep they can go. */
    private final Map<Integer, List<Match<Phrase>>> names = new HashMap<>();

    /** The clauses found so far, by where they start. */
    private final Map<Integer, List<Match<Clause>>> clauses = new HashMap<>();

    /** Whether the rest of the text makes sense from some place on. */
    private final Map<Integer, Boolean> sensible = new HashMap<>();

    /** How many steps it took so far. */
    private int steps;

    /** The furthest place any thing to do could be read up to. */
    private int furthest;

    /** What is known of a name so far. */
    private record Draft(
            int end,
            Set<Form> forms,
            int count,
            boolean canCount,
            List<Set<String>> adjectives,
            Set<String> nouns,
            int cost) {}

    /** What is known of a clause so far. */
    private record Start(
            int end,
            Map<String, List<Phrase>> parts,
            List<Explanation.Span> said,
            int count,
            int cost) {

        Start on(int now, int more) {
            return new Start(now, parts, said, count, cost + more);
        }

        Start said(int now, Explanation.Span piece) {
            final List<Explanation.Span> out = new ArrayList<>(said);
            out.add(piece);
            return new Start(now, parts, List.copyOf(out), count, cost + 1);
        }

        Start with(String part, Match<List<Phrase>> found) {
            final Map<String, List<Phrase>> out = new LinkedHashMap<>(parts);
            out.put(part, found.what());
            return new Start(found.end(), out, said, count, cost + found.cost());
        }
    }

    /**
     * Look for a word.
     *
     * @param word The word, which can be nothing.
     * @param at Where it has to start.
     * @return Where it ends, or -1 if it isn't there.
     */
    private int word(@NonNull String word, int at) {
        if (word.isEmpty()) {
            return at;
        }
        final int start = text.pastSpace(at);
        final int end = start + word.length();
        return text.text().startsWith(word, start) && text.canEnd(end) ? end : -1;
    }

    /**
     * Everywhere one can get by reading any of some words, again and again.
     *
     * @param words The words.
     * @param at Where to start.
     * @return Where they end, and where they start.
     */
    private Set<Integer> past(@NonNull Collection<String> words, int at) {
        final Set<Integer> out = new TreeSet<>();
        final List<Integer> waiting = new ArrayList<>(List.of(at));
        while (!waiting.isEmpty()) {
            final int from = waiting.removeLast();
            if (out.add(from)) {
                for (String word : words) {
                    final int end = word(word, from);
                    if (end > from) {
                        waiting.add(end);
                    }
                }
            }
        }
        return out;
    }

    /**
     * Whether nothing more has to be read.
     *
     * @param at Where the last thing to do ended.
     * @return True if only words are left that change nothing.
     */
    boolean isEnd(int at) {
        final List<String> words = new ArrayList<>(language.skip);
        words.addAll(language.ends);
        return past(words, at).stream().anyMatch(end -> text.pastSpace(end) == text.length());
    }

    /**
     * Where the next thing to do can start.
     *
     * @param last The last one.
     * @return The places, without those from where the rest makes no sense.
     */
    List<Integer> next(@NonNull Match<Clause> last) {
        final List<String> words = new ArrayList<>(language.skip);
        words.addAll(language.then);
        final Set<Integer> out = past(words, last.end());
        if (!language.joining.contains(String.valueOf(last.what().verb().form))) {
            // There has to be a word in between
            out.removeAll(past(language.skip, last.end()));
        }
        return out.stream().filter(this::isSensible).toList();
    }

    /**
     * Whether the rest of the text is things to do.
     *
     * @param at Where the rest starts.
     * @return True if it can be read to the end.
     */
    boolean isSensible(int at) {
        final Boolean known = sensible.get(at);
        if (known != null) {
            return known;
        }
        boolean out = false;
        for (Match<Clause> clause : clauses(at)) {
            if (isEnd(clause.end()) || !next(clause).isEmpty()) {
                out = true;
                break;
            }
        }
        sensible.put(at, out);
        return out;
    }

    /**
     * Whom the text can be for.
     *
     * @return The names, with where what they are to do starts.
     */
    List<Match<Phrase>> addressed() {
        final List<Match<Phrase>> out = new ArrayList<>();
        for (List<Token> pattern : language.addressing) {
            addressed(pattern, 0, new Placed(0, null, null, 0, 0), out);
        }
        out.removeIf(who -> !isSensible(who.end()));
        return out;
    }

    private void addressed(
            @NonNull List<Token> pattern,
            int index,
            @NonNull Placed from,
            @NonNull List<Match<Phrase>> to) {
        if (index == pattern.size()) {
            if (from.name() != null) {
                to.add(new Match<>(from.name(), from.end(), from.cost()));
            }
            return;
        }
        if (pattern.get(index) instanceof Token.Word word) {
            final int end = word(word.word(), from.end());
            if (end >= 0) {
                addressed(
                        pattern,
                        index + 1,
                        new Placed(end, from.name(), null, 0, from.cost() + 1),
                        to);
            }
            return;
        }
        for (Match<Phrase> name : simple(from.end())) {
            if (name.what().kind() == Phrase.Kind.NAMED) {
                addressed(
                        pattern,
                        index + 1,
                        new Placed(name.end(), name.what(), null, 0, from.cost() + name.cost()),
                        to);
            }
        }
    }

    /**
     * Every name without a place that starts somewhere.
     *
     * @param at Where.
     * @return The names.
     */
    private List<Match<Phrase>> simple(int at) {
        final List<Match<Phrase>> known = simple.get(at);
        if (known != null) {
            return known;
        }
        final Map<Match<Phrase>, Match<Phrase>> out = new LinkedHashMap<>();
        for (List<Token> pattern : language.names) {
            named(pattern, 0, at, new Draft(at, null, 0, true, List.of(), Set.of(), 0), out);
        }
        language.stands.find(
                text,
                at,
                (end, stand) ->
                        add(
                                out,
                                new Phrase(
                                        stand.kind(),
                                        Set.of(),
                                        List.of(),
                                        stand.count(),
                                        true,
                                        stand.forms(),
                                        null,
                                        null,
                                        text.typed(at, end),
                                        text.span(at, end)),
                                end,
                                1));
        final List<Match<Phrase>> found = List.copyOf(out.values());
        simple.put(at, found);
        return found;
    }

    /**
     * Keep the cheapest of what is the same.
     *
     * @param to What was found so far.
     * @param what What was found.
     * @param end Where it ends.
     * @param cost How unlikely it is.
     */
    private static <T> void add(
            @NonNull Map<Match<T>, Match<T>> to, @NonNull T what, int end, int cost) {
        to.merge(
                new Match<>(what, end, 0),
                new Match<>(what, end, cost),
                (one, other) -> one.cost() <= other.cost() ? one : other);
    }

    /**
     * Read the rest of a name.
     *
     * @param pattern How it is built.
     * @param index Which piece is next.
     * @param start Where the name starts.
     * @param from What was read so far.
     * @param to Told about each whole name.
     */
    private void named(
            @NonNull List<Token> pattern,
            int index,
            int start,
            @NonNull Draft from,
            @NonNull Map<Match<Phrase>, Match<Phrase>> to) {
        if (++steps > MOST_STEPS) {
            return;
        }
        if (index == pattern.size()) {
            finishName(start, from, to);
            return;
        }
        if (pattern.get(index) instanceof Token.Word word) {
            final int end = word(word.word(), from.end());
            if (end >= 0) {
                named(pattern, index + 1, start, moved(from, end, from.forms()), to);
            }
            return;
        }
        final Token.Slot slot = (Token.Slot) pattern.get(index);
        if (slot.isOptional()) {
            named(pattern, index + 1, start, from, to);
        }
        final int next = slot.isRepeated() ? index : index + 1;
        switch (slot.name()) {
            case LanguageReader.ARTICLE ->
                    language.articles.find(
                            text,
                            from.end(),
                            (end, forms) -> {
                                final Set<Form> shared =
                                        Form.shared(from.forms(), forms.isEmpty() ? null : forms);
                                if (fits(shared)) {
                                    named(pattern, next, start, moved(from, end, shared), to);
                                }
                            });
            case LanguageReader.NUMBER ->
                    numbers(from.end())
                            .forEach(
                                    number ->
                                            named(
                                                    pattern,
                                                    next,
                                                    start,
                                                    new Draft(
                                                            number.end(),
                                                            from.forms(),
                                                            number.what(),
                                                            from.canCount(),
                                                            from.adjectives(),
                                                            from.nouns(),
                                                            from.cost() + 1),
                                                    to));
            case LanguageReader.ADJECTIVE ->
                    adjectives(from).forEach(more -> named(pattern, next, start, more, to));
            default -> nouns(from).forEach(more -> named(pattern, next, start, more, to));
        }
    }

    private void finishName(
            int start, @NonNull Draft from, @NonNull Map<Match<Phrase>, Match<Phrase>> to) {
        // Without a noun, it would be about anything
        if (!from.nouns().isEmpty()) {
            final boolean isAny = from.nouns().contains(ANYTHING);
            add(
                    to,
                    new Phrase(
                            isAny ? Phrase.Kind.ANY : Phrase.Kind.NAMED,
                            isAny ? Set.of() : from.nouns(),
                            from.adjectives(),
                            from.count(),
                            from.canCount(),
                            from.forms(),
                            null,
                            null,
                            text.typed(start, from.end()),
                            text.span(start, from.end())),
                    from.end(),
                    from.cost());
        }
    }

    private static boolean fits(Set<Form> forms) {
        return forms == null || !forms.isEmpty();
    }

    private static Draft moved(@NonNull Draft from, int end, Set<Form> forms) {
        return new Draft(
                end,
                forms,
                from.count(),
                from.canCount(),
                from.adjectives(),
                from.nouns(),
                from.cost() + 1);
    }

    /**
     * Every number that starts somewhere, in words or in digits.
     *
     * @param at Where.
     * @return The numbers.
     */
    private List<Match<Integer>> numbers(int at) {
        final List<Match<Integer>> out = new ArrayList<>();
        language.numbers.find(text, at, (end, number) -> out.add(new Match<>(number, end, 1)));
        final int start = text.pastSpace(at);
        int end = start;
        int number = 0;
        while (end < text.length() && Character.isDigit(text.text().charAt(end)) && number < 1000) {
            number = number * 10 + Character.digit(text.text().charAt(end), 10);
            ++end;
        }
        if (number > 0 && text.canEnd(end)) {
            out.add(new Match<>(number, end, 1));
        }
        return out;
    }

    private Collection<Draft> adjectives(@NonNull Draft from) {
        final Map<Integer, Map<Set<Form>, Set<String>>> found = new LinkedHashMap<>();
        language.adjectives.find(
                text,
                from.end(),
                (end, adjective) ->
                        found.computeIfAbsent(end, key -> new HashMap<>())
                                .computeIfAbsent(adjective.forms(), key -> new TreeSet<>())
                                .add(adjective.key()));
        final List<Draft> out = new ArrayList<>();
        found.forEach(
                (end, words) ->
                        words.forEach(
                                (forms, keys) -> {
                                    final Set<Form> shared = Form.shared(from.forms(), forms);
                                    if (fits(shared)) {
                                        final List<Set<String>> all =
                                                new ArrayList<>(from.adjectives());
                                        all.add(keys);
                                        out.add(
                                                new Draft(
                                                        end,
                                                        shared,
                                                        from.count(),
                                                        from.canCount(),
                                                        List.copyOf(all),
                                                        from.nouns(),
                                                        from.cost() + 1));
                                    }
                                }));
        return out;
    }

    /**
     * Every noun a name can go on with. What the same word can mean stays together.
     *
     * @param from The name so far.
     * @return The names with a noun.
     */
    private Collection<Draft> nouns(@NonNull Draft from) {
        final Map<Draft, Set<String>> found = new LinkedHashMap<>();
        language.nouns.find(
                text,
                from.end(),
                (end, noun) -> {
                    final Set<Form> shared = Form.shared(from.forms(), noun.forms());
                    if (fits(shared)) {
                        found.computeIfAbsent(
                                        new Draft(
                                                end,
                                                shared,
                                                from.count(),
                                                noun.canCount(),
                                                from.adjectives(),
                                                Set.of(),
                                                from.cost() + 1),
                                        key -> new TreeSet<>())
                                .add(noun.key());
                    }
                });
        // "The wooden one"
        language.stands.find(
                text,
                from.end(),
                (end, stand) -> {
                    final Set<Form> shared = Form.shared(from.forms(), stand.forms());
                    final boolean isMore = from.cost() > 0;
                    if (stand.kind() == Phrase.Kind.ANY && isMore && fits(shared)) {
                        found.put(
                                new Draft(
                                        end,
                                        shared,
                                        from.count() == 0 ? stand.count() : from.count(),
                                        true,
                                        from.adjectives(),
                                        Set.of(),
                                        from.cost() + 1),
                                Set.of(ANYTHING));
                    }
                });
        final List<Draft> out = new ArrayList<>();
        found.forEach(
                (draft, keys) ->
                        out.add(
                                new Draft(
                                        draft.end(),
                                        draft.forms(),
                                        draft.count(),
                                        draft.canCount(),
                                        draft.adjectives(),
                                        keys,
                                        draft.cost())));
        return out;
    }

    /**
     * Every name that starts somewhere, with or without a place.
     *
     * @param at Where.
     * @param depth How many places can be in each other.
     * @return The names.
     */
    private List<Match<Phrase>> names(int at, int depth) {
        final int key = at * (DEEPEST + 1) + depth;
        final List<Match<Phrase>> known = names.get(key);
        if (known != null) {
            return known;
        }
        final Map<Match<Phrase>, Match<Phrase>> out = new LinkedHashMap<>();
        for (Match<Phrase> name : simple(at)) {
            add(out, name.what(), name.end(), name.cost());
        }
        List<Match<Phrase>> last = List.copyOf(out.values());
        // Names can start with a name, so each round builds on what the one before found
        for (int i = 0; i < depth && (i == 0 || !last.isEmpty()); ++i) {
            final Map<Match<Phrase>, Match<Phrase>> found = new LinkedHashMap<>();
            for (Map.Entry<String, List<List<Token>>> place : language.places.entrySet()) {
                for (List<Token> pattern : place.getValue()) {
                    placed(
                            new Placing(place.getKey(), pattern, at, depth, last, found),
                            0,
                            new Placed(at, null, null, 0, 0));
                }
            }
            found.keySet().removeAll(out.keySet());
            out.putAll(found);
            last = List.copyOf(found.values());
        }
        final List<Match<Phrase>> all = List.copyOf(out.values());
        names.put(key, all);
        return all;
    }

    /** What a name with a place is made from. */
    private record Placing(
            String relation,
            List<Token> pattern,
            int start,
            int depth,
            List<Match<Phrase>> first,
            Map<Match<Phrase>, Match<Phrase>> to) {}

    /** What is known of a name with a place so far. */
    private record Placed(int end, Phrase name, Phrase place, int count, int cost) {}

    private void placed(@NonNull Placing how, int index, @NonNull Placed from) {
        if (++steps > MOST_STEPS) {
            return;
        }
        if (index == how.pattern().size()) {
            if (from.name() != null) {
                add(
                        how.to(),
                        from.name()
                                .at(
                                        how.relation(),
                                        from.place(),
                                        from.count(),
                                        text.typed(how.start(), from.end()),
                                        text.span(how.start(), from.end())),
                        from.end(),
                        from.cost());
            }
            return;
        }
        if (how.pattern().get(index) instanceof Token.Word word) {
            final int end = word(word.word(), from.end());
            if (end >= 0) {
                placed(
                        how,
                        index + 1,
                        new Placed(end, from.name(), from.place(), from.count(), from.cost() + 1));
            }
            return;
        }
        final Token.Slot slot = (Token.Slot) how.pattern().get(index);
        if (slot.isOptional()) {
            placed(how, index + 1, from);
        }
        if (LanguageReader.NUMBER.equals(slot.name())) {
            for (Match<Integer> number : numbers(from.end())) {
                placed(
                        how,
                        index + 1,
                        new Placed(
                                number.end(),
                                from.name(),
                                from.place(),
                                number.what(),
                                from.cost() + 1));
            }
            return;
        }
        final boolean isName = LanguageReader.NAME.equals(slot.name());
        final Form wanted = slot.form() == null ? null : Form.of(slot.form());
        final List<Match<Phrase>> there =
                index == 0 ? how.first() : names(from.end(), how.depth() - 1);
        for (Match<Phrase> found : there) {
            final Phrase what = found.what();
            final Set<Form> forms = Form.only(what.forms(), wanted);
            final boolean isGood =
                    fits(forms)
                            && (!isName
                                    || what.relation() == null
                                            && (what.kind() == Phrase.Kind.NAMED
                                                    || what.kind() == Phrase.Kind.ANY));
            if (isGood) {
                final Phrase now = what.withForms(forms);
                placed(
                        how,
                        index + 1,
                        new Placed(
                                found.end(),
                                isName ? now : from.name(),
                                isName ? from.place() : now,
                                from.count(),
                                from.cost() + found.cost()));
            }
        }
    }

    /**
     * Every way to read a part of a sentence somewhere.
     *
     * @param verb The verb it goes with.
     * @param part The part.
     * @param slot The slot of the sentence it is in.
     * @param at Where.
     * @return The names, several if there are words like "and" between them.
     */
    private List<Match<List<Phrase>>> part(
            @NonNull Verb verb, @NonNull String part, @NonNull String slot, int at) {
        final List<Match<List<Phrase>>> out = new ArrayList<>();
        for (Mark mark : marks(verb, part)) {
            if (mark.onlyIn() != null && !mark.onlyIn().equals(slot)) {
                continue;
            }
            final int start = word(mark.before(), at);
            if (start >= 0) {
                final int cost =
                        mark.worse()
                                + (mark.before().isEmpty() ? 0 : 1)
                                + (mark.after().isEmpty() ? 0 : 1);
                listed(mark, new Match<>(List.of(), start, cost), out);
            }
        }
        return out;
    }

    private List<Mark> marks(@NonNull Verb verb, @NonNull String part) {
        return verb.marks.getOrDefault(part, language.parts.getOrDefault(part, List.of()));
    }

    /**
     * Read one more name of a list.
     *
     * @param mark How the list is marked.
     * @param from The names so far.
     * @param to Told about each whole list.
     */
    private void listed(
            @NonNull Mark mark,
            @NonNull Match<List<Phrase>> from,
            @NonNull List<Match<List<Phrase>>> to) {
        if (++steps > MOST_STEPS) {
            return;
        }
        for (Match<Phrase> name : names(from.end(), DEEPEST)) {
            final Set<Form> forms = Form.only(name.what().forms(), mark.form());
            if (!fits(forms)) {
                continue;
            }
            final List<Phrase> all = new ArrayList<>(from.what());
            all.add(name.what().withForms(forms));
            final int cost = from.cost() + name.cost();
            final int end = word(mark.after(), name.end());
            if (end >= 0) {
                to.add(new Match<>(List.copyOf(all), end, cost));
            }
            for (String between : language.between) {
                final int next = word(between, name.end());
                if (next >= 0) {
                    listed(mark, new Match<>(List.copyOf(all), next, cost + 1), to);
                }
            }
        }
    }

    /**
     * Every single thing to do that starts somewhere.
     *
     * @param at Where.
     * @return The things to do.
     */
    List<Match<Clause>> clauses(int at) {
        final List<Match<Clause>> known = clauses.get(at);
        if (known != null) {
            return known;
        }
        final Map<Match<Clause>, Match<Clause>> out = new LinkedHashMap<>();
        for (Verb verb : language.verbs) {
            if (text.text().indexOf(verb.word, at) < 0) {
                continue;
            }
            for (List<Token> sentence :
                    verb.sentences == null ? language.sentences : verb.sentences) {
                if (isFor(sentence, verb)) {
                    clause(verb, sentence, 0, new Start(at, Map.of(), List.of(), 0, 0), out);
                }
            }
        }
        final List<Match<Clause>> found = List.copyOf(out.values());
        clauses.put(at, found);
        return found;
    }

    /**
     * Whether a verb can go into a sentence.
     *
     * @param sentence The sentence.
     * @param verb The verb.
     * @return True if it can.
     */
    private boolean isFor(@NonNull List<Token> sentence, @NonNull Verb verb) {
        final Token.Slot slot = LanguageReader.verbSlot(sentence);
        if (slot == null) {
            return verb.sentences != null;
        }
        final boolean hasEnd =
                sentence.stream()
                        .anyMatch(
                                token ->
                                        token instanceof Token.Slot other
                                                && LanguageReader.END.equals(other.name()));
        return (verb.end == null || hasEnd)
                && (slot.form() == null
                        ? verb.form == null || !language.askedFor.contains(verb.form)
                        : slot.form().equals(verb.form));
    }

    /**
     * Read the rest of a clause.
     *
     * @param verb Its verb.
     * @param sentence How it is built.
     * @param index Which piece is next.
     * @param from What was read so far.
     * @param to Told about each whole clause.
     */
    private void clause(
            @NonNull Verb verb,
            @NonNull List<Token> sentence,
            int index,
            @NonNull Start from,
            @NonNull Map<Match<Clause>, Match<Clause>> to) {
        if (++steps > MOST_STEPS) {
            return;
        }
        furthest = Math.max(furthest, from.end());
        for (String word : language.skip) {
            final int end = word(word, from.end());
            if (end > from.end()) {
                clause(verb, sentence, index, from.on(end, 1), to);
            }
        }
        if (index == sentence.size()) {
            add(
                    to,
                    new Clause(verb, from.parts(), from.said(), from.count()),
                    from.end(),
                    from.cost());
            return;
        }
        if (sentence.get(index) instanceof Token.Word word) {
            final int end = word(word.word(), from.end());
            if (end >= 0) {
                clause(verb, sentence, index + 1, from.said(end, text.span(from.end(), end)), to);
            }
            return;
        }
        final String slot = ((Token.Slot) sentence.get(index)).name();
        switch (slot) {
            case LanguageReader.VERB -> {
                final int end = word(verb.word, from.end());
                if (end > from.end()) {
                    final Start next = from.said(end, text.span(from.end(), end));
                    clause(verb, sentence, index + 1, next, to);
                }
            }
            case LanguageReader.END -> {
                final int end = verb.end == null ? from.end() : word(verb.end, from.end());
                if (end >= 0) {
                    final Start next =
                            verb.end == null ? from : from.said(end, text.span(from.end(), end));
                    clause(verb, sentence, index + 1, next, to);
                }
            }
            case LanguageReader.OTHERS, LanguageReader.ANY -> {
                clause(verb, sentence, index + 1, from, to);
                final Set<String> possible = possible(verb);
                if (LanguageReader.OTHERS.equals(slot)) {
                    possible.remove(Language.OBJECT);
                }
                for (String part : possible) {
                    more(verb, part, slot, from)
                            .forEach(start -> clause(verb, sentence, index, start, to));
                }
            }
            default -> {
                if (possible(verb).contains(slot)) {
                    more(verb, slot, slot, from)
                            .forEach(start -> clause(verb, sentence, index + 1, start, to));
                }
                if (Language.OBJECT.equals(slot) && !from.parts().containsKey(slot)) {
                    clause(verb, sentence, index + 1, from.on(from.end(), NO_OBJECT), to);
                }
            }
        }
    }

    /**
     * The parts a sentence with some verb can have.
     *
     * @param verb The verb.
     * @return The parts.
     */
    private static Set<String> possible(@NonNull Verb verb) {
        final Set<String> out = new TreeSet<>(verb.said.values());
        if (out.contains(Language.OBJECT)) {
            out.add(Language.FROM);
            out.add(Language.COUNT);
        }
        return out;
    }

    /**
     * Read one more part of a clause.
     *
     * @param verb The verb.
     * @param part The part.
     * @param slot The slot of the sentence it is in.
     * @param from What was read so far.
     * @return Every way to go on.
     */
    private List<Start> more(
            @NonNull Verb verb, @NonNull String part, @NonNull String slot, @NonNull Start from) {
        final List<Start> out = new ArrayList<>();
        if (Language.COUNT.equals(part)) {
            if (from.count() == 0) {
                for (Mark mark : marks(verb, part)) {
                    final int start = word(mark.before(), from.end());
                    if (start >= 0) {
                        for (Match<Integer> number : numbers(start)) {
                            final int end = word(mark.after(), number.end());
                            if (end >= 0) {
                                out.add(
                                        new Start(
                                                end,
                                                from.parts(),
                                                from.said(),
                                                number.what(),
                                                from.cost() + mark.worse() + 1));
                            }
                        }
                    }
                }
            }
            return out;
        }
        if (!from.parts().containsKey(part)) {
            part(verb, part, slot, from.end()).forEach(found -> out.add(from.with(part, found)));
        }
        return out;
    }

    /**
     * Every way to read all of the text as names, marked like some part of a sentence or not at
     * all.
     *
     * @return The names.
     */
    List<Match<List<Phrase>>> named() {
        final Set<Mark> marks = new LinkedHashSet<>();
        marks.add(new Mark("", "", null, 0, null));
        language.parts.values().forEach(marks::addAll);
        final List<Match<List<Phrase>>> out = new ArrayList<>();
        for (int at : past(language.skip, 0)) {
            for (Mark mark : marks) {
                final int start = word(mark.before(), at);
                if (start >= 0) {
                    listed(mark, new Match<>(List.of(), start, mark.before().length()), out);
                }
            }
        }
        out.removeIf(names -> !isEnd(names.end()));
        return out;
    }

    /**
     * How far the text could be read, whether or not it makes sense up to there.
     *
     * @return The place in what was typed.
     */
    int readTo() {
        return text.span(0, furthest).end();
    }

    /**
     * What is in the text that isn't a word.
     *
     * @return How it was typed, or empty if all of it is words.
     */
    String unknown() {
        final int length = text.length();
        // Everywhere one can get from the start by reading words
        final Set<Integer> reached = new HashSet<>(Set.of(0));
        int last = 0;
        final Map<Integer, Set<Integer>> words = new HashMap<>();
        for (int i = 0; i < length; ++i) {
            final Set<Integer> found = new TreeSet<>();
            final int at = i;
            language.all.find(text, i, (end, word) -> found.add(end));
            numbers(i).forEach(number -> found.add(number.end()));
            if (text.edges().get(at)) {
                words.put(i, found);
            }
            if (reached.contains(i)) {
                last = i;
                reached.addAll(words.getOrDefault(i, Set.of()));
            }
        }
        if (reached.contains(length)) {
            return "";
        }
        // From where one can read words to the end. In between is what nobody knows
        int next = length;
        if (text.isSpaced()) {
            for (int i = text.pastSpace(last) + 1; i < length && next == length; ++i) {
                final boolean isStart = !Character.isLetterOrDigit(text.text().charAt(i - 1));
                if (isStart && !words.getOrDefault(i, Set.of()).isEmpty()) {
                    next = i;
                }
            }
        } else {
            final Set<Integer> good = new HashSet<>(Set.of(length));
            for (int i = length - 1; i > last; --i) {
                if (words.getOrDefault(i, Set.of()).stream().anyMatch(good::contains)) {
                    good.add(i);
                    next = i;
                }
            }
        }
        return text.typed(text.pastSpace(last), next);
    }

    /**
     * Every word in the text.
     *
     * @return How each was typed, with what it is for.
     */
    List<Found> words() {
        final List<Found> out = new ArrayList<>();
        for (int i = 0; i < text.length(); ++i) {
            final int start = i;
            final boolean isStart =
                    text.edges().get(i)
                            && text.pastSpace(i) == i
                            && (!text.isSpaced() || i == 0 || text.canEnd(i));
            if (isStart) {
                language.all.find(
                        text,
                        i,
                        (end, use) ->
                                out.add(
                                        new Found(
                                                text.span(start, end).at(),
                                                text.typed(start, end),
                                                use)));
            }
        }
        return out;
    }

    /**
     * A word.
     *
     * @param at Where it starts in what was typed.
     * @param word How it was typed.
     * @param use What it is for.
     */
    record Found(int at, @NonNull String word, @NonNull String use) {}
}
