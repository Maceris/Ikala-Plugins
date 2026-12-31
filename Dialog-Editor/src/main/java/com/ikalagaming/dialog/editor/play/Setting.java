package com.ikalagaming.dialog.editor.play;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;

import java.util.List;
import java.util.Objects;

/** Something about how things are that a conversation asks about, to change while playing it. */
@Getter
public final class Setting {

    /** What a flag is that is true. */
    public static final String YES = "yes";

    /** What a flag is that isn't. */
    public static final String NO = "no";

    /** What it is about, which stays the same when files change. */
    private final String id;

    /** What it belongs to, such as quests. */
    private final String group;

    /** What it is called. */
    private final String label;

    /** What it can be, or none if it is a number. */
    private final List<String> options;

    /** The least it can be, if it is a number. */
    private final int least;

    /** The most it can be, if it is a number. */
    private final int most;

    /** What it is at first. */
    private final String usual;

    /** What it is. */
    private String value;

    /** What else there is to know about it now, or empty. */
    @Setter @NonNull private String note = "";

    private Setting(
            String id,
            String group,
            String label,
            List<String> options,
            int least,
            int most,
            String usual) {
        this.id = id;
        this.group = group;
        this.label = label;
        this.options = List.copyOf(options);
        this.least = least;
        this.most = most;
        this.usual = usual;
        value = usual;
    }

    /**
     * Something that is true or not.
     *
     * @param id What it is about.
     * @param group What it belongs to.
     * @param label What it is called.
     * @param usual Whether it is true at first.
     * @return The setting.
     */
    public static Setting flag(
            @NonNull String id, @NonNull String group, @NonNull String label, boolean usual) {
        return new Setting(id, group, label, List.of(NO, YES), 0, 0, usual ? YES : NO);
    }

    /**
     * Something that is one of several.
     *
     * @param id What it is about.
     * @param group What it belongs to.
     * @param label What it is called.
     * @param options What it can be, of which there has to be something.
     * @param usual What it is at first.
     * @return The setting.
     */
    public static Setting choice(
            @NonNull String id,
            @NonNull String group,
            @NonNull String label,
            @NonNull List<String> options,
            @NonNull String usual) {
        return new Setting(id, group, label, options, 0, 0, usual);
    }

    /**
     * A number.
     *
     * @param id What it is about.
     * @param group What it belongs to.
     * @param label What it is called.
     * @param least The least it can be.
     * @param most The most it can be.
     * @param usual What it is at first.
     * @return The setting.
     */
    public static Setting number(
            @NonNull String id,
            @NonNull String group,
            @NonNull String label,
            int least,
            int most,
            int usual) {
        return new Setting(id, group, label, List.of(), least, most, String.valueOf(usual));
    }

    /**
     * Whether it is a number.
     *
     * @return True if so.
     */
    public boolean isNumber() {
        return options.isEmpty();
    }

    /**
     * Whether it is only true or not.
     *
     * @return True if so.
     */
    public boolean isFlag() {
        return options.equals(List.of(NO, YES));
    }

    /**
     * Whether it is true.
     *
     * @return True if so.
     */
    public boolean isOn() {
        return YES.equals(value);
    }

    /**
     * The number it is.
     *
     * @return The number.
     */
    public int number() {
        return Integer.parseInt(value);
    }

    /**
     * Make it something else.
     *
     * @param to What. Anything it can't be changes nothing.
     * @return Whether it is different now.
     */
    public boolean set(@NonNull String to) {
        String next = to;
        if (isNumber()) {
            try {
                next = String.valueOf(Math.clamp(Integer.parseInt(to), least, most));
            } catch (NumberFormatException e) {
                return false;
            }
        } else if (!options.contains(to)) {
            return false;
        }
        final boolean isNew = !Objects.equals(next, value);
        value = next;
        return isNew;
    }

    /**
     * Make it true or not.
     *
     * @param is Whether it is true.
     * @return Whether it is different now.
     */
    public boolean set(boolean is) {
        return set(is ? YES : NO);
    }

    /**
     * Make it another number.
     *
     * @param to The number. It is kept between the least and the most.
     * @return Whether it is different now.
     */
    public boolean set(int to) {
        return set(String.valueOf(to));
    }
}
