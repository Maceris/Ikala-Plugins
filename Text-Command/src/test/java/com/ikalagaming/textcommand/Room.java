package com.ikalagaming.textcommand;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A room with a few things in it.
 *
 * @param self Who acts.
 * @param things Everything in it by ID, the closest first.
 */
record Room(String self, Map<String, Thing> things) implements World<String> {

    /** Who usually acts. */
    static final String ME = "me";

    /**
     * A thing.
     *
     * @param noun What it is called.
     * @param relation How it is at a place, or null.
     * @param place The place, or null.
     * @param tags What is true of it.
     */
    record Thing(String noun, String relation, String place, Set<String> tags) {}

    /**
     * The room the sentences are about.
     *
     * @return The room.
     */
    static Room usual() {
        return new Room(ME, Map.of())
                .with("me", "me", null, null, "person")
                .with("torch", "torch", "held_by", ME, "lighter", "burnable", "burning")
                .with("bucket", "bucket", "held_by", ME, "vessel")
                .with("mug3", "mug", "held_by", ME)
                .with("table", "table", null, null, "burnable", "wooden", "supporter")
                .with("tinderbox", "tinderbox", "on", "table", "lighter")
                .with("mug1", "mug", "on", "table")
                .with("scraps", "scraps", null, null, "burnable", "wooden")
                .with("chair", "chair", null, null, "burnable", "wooden")
                .with("chest", "chest", null, null, "container", "openable")
                .with("bar", "bar", null, null, "supporter")
                .with("mug2", "mug", "on", "bar")
                .with("barkeep", "barkeep", null, null, "person")
                .with("mira", "mira", null, null, "person")
                .with("water_barrel", "water_barrel", null, null, "container", "water")
                .with("door", "door", null, null, "openable");
    }

    Room with(String id, String noun, String relation, String place, String... tags) {
        final Map<String, Thing> out = new LinkedHashMap<>(things);
        out.put(id, new Thing(noun, relation, place, Set.copyOf(Arrays.asList(tags))));
        return new Room(self, out);
    }

    Room without(String id) {
        final Map<String, Thing> out = new LinkedHashMap<>(things);
        out.remove(id);
        return new Room(self, out);
    }

    private Room moved(String id, String relation, String place) {
        final Map<String, Thing> out = new LinkedHashMap<>(things);
        out.computeIfPresent(
                id, (key, thing) -> new Thing(thing.noun(), relation, place, thing.tags()));
        return new Room(self, out);
    }

    @Override
    public Collection<String> known() {
        return things.keySet();
    }

    @Override
    public boolean isCalled(String thing, String noun) {
        return things.get(thing).noun().equals(noun);
    }

    @Override
    public boolean is(String thing, String adjective) {
        return things.get(thing).tags().contains(adjective);
    }

    @Override
    public boolean isAt(String thing, String relation, String place) {
        return relation.equals(things.get(thing).relation()) && isFrom(thing, place);
    }

    @Override
    public boolean isFrom(String thing, String place) {
        return place.equals(things.get(thing).place());
    }

    @Override
    public boolean areAlike(String one, String other) {
        return things.get(one).noun().equals(things.get(other).noun());
    }

    @Override
    public boolean areOneKind(String one, String other) {
        return areAlike(one, other);
    }

    @Override
    public boolean isCarried(String thing) {
        return isAt(thing, "held_by", self);
    }

    @Override
    public long distance(String thing) {
        return new ArrayList<>(things.keySet()).indexOf(thing);
    }

    @Override
    public int against(String action, Map<String, String> involved) {
        final String patient = involved.get("patient");
        final String instrument = involved.get("instrument");
        int out = 0;
        if (patient != null) {
            final boolean isGood =
                    switch (action) {
                        case "light" -> is(patient, "burnable") && !is(patient, "burning");
                        case "take" -> !isCarried(patient) && !is(patient, "person");
                        case "open" -> is(patient, "openable");
                        case "put_in" -> is(patient, "container");
                        case "put_on" -> is(patient, "supporter");
                        case "give" -> is(patient, "person") && !patient.equals(self);
                        case "fill" -> is(patient, "water");
                        default -> !patient.equals(self);
                    };
            out += isGood ? 0 : 1;
        }
        if (instrument != null) {
            final boolean isGood =
                    switch (action) {
                        case "light" -> is(instrument, "lighter");
                        case "fill" -> is(instrument, "vessel");
                        case "put_in", "put_on", "give" -> isCarried(instrument);
                        default -> true;
                    };
            out += isGood && !instrument.equals(patient) ? 0 : 1;
        }
        return out;
    }

    @Override
    public World<String> after(Order<String> order) {
        final String patient = order.things().get("patient");
        return switch (order.action()) {
            case "take" -> moved(patient, "held_by", self);
            case "put_in" -> moved(order.things().get("instrument"), "in", patient);
            default -> this;
        };
    }

    @Override
    public Optional<World<String>> as(String who) {
        return "mira".equals(who) ? Optional.of(new Room(who, things)) : Optional.empty();
    }
}
