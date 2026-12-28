package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Everything there is to know about a language to understand it, made by a {@link LanguageReader}.
 * It never changes.
 */
public final class Language {

    /** The part of a sentence that someone acts on, like the table in "break the table". */
    public static final String OBJECT = "object";

    /** The part that says what it is done with. */
    public static final String TOOL = "tool";

    /**
     * The part that says where the object is taken from. Any action with an object can have it, to
     * tell which one is meant.
     */
    public static final String FROM = "from";

    /** The part that says how many objects, where that is apart from its name. */
    static final String COUNT = "count";

    /**
     * What a word of a name means.
     *
     * @param forms The forms it could be, or null for any.
     * @param key What it was added as.
     * @param canCount Whether its form can say that it is several.
     */
    record Noun(Set<Form> forms, @NonNull String key, boolean canCount) {}

    /**
     * A word that stands for a thing without naming it.
     *
     * @param kind What it stands for.
     * @param forms The forms it could be, or null for any.
     * @param count How many, or 0 if it doesn't say.
     */
    record Stand(@NonNull Phrase.Kind kind, Set<Form> forms, int count) {}

    /**
     * An adjective.
     *
     * @param forms The forms it could be, or null for any.
     * @param key What it was added as.
     */
    record Adjective(Set<Form> forms, @NonNull String key) {}

    /** Evens out what is typed. */
    final Writing writing;

    /** Words that change nothing, like "please". */
    final List<String> skip;

    /** What can be between two things to do. */
    final List<String> then;

    /** What can be at the end. */
    final List<String> ends;

    /** What can be between two names. */
    final List<String> between;

    /** Ways to say whom to tell. */
    final List<List<Token>> addressing;

    /** The usual sentences. */
    final List<List<Token>> sentences;

    /** How names are built. */
    final List<List<Token>> names;

    /** How names with a place are built, by how things are at it. */
    final Map<String, List<List<Token>>> places;

    /** How each part of a sentence is marked. */
    final Map<String, List<Mark>> parts;

    /** The parts that mean what was mentioned last if they are left out. */
    final Set<String> mayOmit;

    /** Forms that mean several, unless a number says how many. */
    final List<Form> several;

    /** Forms of verbs after which something else to do can follow without a word in between. */
    final Set<String> joining;

    /** Forms of verbs that only fit where a sentence asks for them. */
    final Set<String> askedFor;

    /** Articles, with their forms. */
    final WordList<Set<Form>> articles;

    /** Words for numbers. */
    final WordList<Integer> numbers;

    /** Adjectives. */
    final WordList<Adjective> adjectives;

    /** Nouns. */
    final WordList<Noun> nouns;

    /** Words that stand for things. */
    final WordList<Stand> stands;

    /** Ways to say each action. */
    final List<Verb> verbs;

    /** Every word there is, with what it is for. */
    final WordList<String> all;

    /** The actions there is a way to say. */
    private final Set<String> actions = new TreeSet<>();

    Language(@NonNull LanguageReader from) {
        writing = from.writing;
        skip = List.copyOf(from.skip);
        then = List.copyOf(from.then);
        ends = List.copyOf(from.ends);
        between = List.copyOf(from.between);
        addressing = List.copyOf(from.addressing);
        sentences = List.copyOf(from.sentences);
        names = List.copyOf(from.names);
        places = from.places;
        parts = from.parts;
        mayOmit = Set.copyOf(from.mayOmit);
        several = List.copyOf(from.several);
        joining = Set.copyOf(from.joining);
        askedFor = Set.copyOf(from.askedFor);
        articles = from.articles;
        numbers = from.numbers;
        adjectives = from.adjectives;
        nouns = from.nouns;
        stands = from.stands;
        verbs = List.copyOf(from.verbs);
        all = from.all;
        verbs.forEach(verb -> actions.add(verb.action.id()));
    }

    /**
     * Whether there is a way to say an action.
     *
     * @param action Its ID.
     * @return True if there is.
     */
    public boolean canSay(@NonNull String action) {
        return actions.contains(action);
    }

    /**
     * Whether a name's form alone says that it is several.
     *
     * @param forms The forms it could have, or null for any.
     * @return True if each of them says so.
     */
    boolean isSeveral(Set<Form> forms) {
        return forms != null
                && !forms.isEmpty()
                && !several.isEmpty()
                && forms.stream().allMatch(form -> several.stream().anyMatch(form::has));
    }
}
