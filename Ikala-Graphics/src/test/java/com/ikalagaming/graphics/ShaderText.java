package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import lombok.NonNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A shader's source, for checking without a GPU that Java code with the same math still matches it.
 * Comments are left out, and comparing ignores whitespace and how numbers are written, so {@code
 * 1.0} is the same as {@code 1}.
 */
public final class ShaderText {

    private static final Pattern COMMENT = Pattern.compile("//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);

    /** A number on its own, not part of a name or a swizzle. */
    private static final Pattern NUMBER =
            Pattern.compile("(?<![\\w.])(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?[fFuU]?(?!\\w)");

    private final String name;
    private final String code;

    private ShaderText(String name, String code) {
        this.name = name;
        this.code = code;
    }

    /**
     * Read a shader.
     *
     * @param path Its path in the shaders folder.
     * @return Its source without comments.
     */
    public static ShaderText of(@NonNull String path) {
        try (InputStream in = ShaderText.class.getResourceAsStream("/shaders/" + path)) {
            assertNotNull(in, "No shader " + path);
            final String source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return new ShaderText(path, COMMENT.matcher(source.replace("\r", "")).replaceAll(""));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The source.
     *
     * @return The code without comments.
     */
    public String code() {
        return code;
    }

    /**
     * Only the inside of one function, the first with that name.
     *
     * @param function The function's name.
     * @return What is between its braces.
     */
    public ShaderText function(@NonNull String function) {
        final Matcher start =
                Pattern.compile("\\b" + function + "\\s*\\([^{};]*\\)\\s*\\{").matcher(code);
        assertTrue(start.find(), () -> "No function " + function + " in " + name);
        int depth = 1;
        int end = start.end();
        while (depth > 0) {
            assertTrue(end < code.length(), () -> function + " in " + name + " never ends");
            final char c = code.charAt(end++);
            depth += c == '{' ? 1 : c == '}' ? -1 : 0;
        }
        return new ShaderText(name + " " + function, code.substring(start.end(), end - 1));
    }

    /**
     * The value of a constant given as a number or as one number over another.
     *
     * @param constant The constant's name.
     * @return Its value as the shader has it, in single precision.
     */
    public float constant(@NonNull String constant) {
        final Matcher matcher =
                Pattern.compile("\\bconst\\s+\\w+\\s+" + constant + "\\s*=([^;]*);").matcher(code);
        assertTrue(matcher.find(), () -> "No constant " + constant + " in " + name);
        final String[] parts = normalize(matcher.group(1)).split("/");
        double value = Double.parseDouble(parts[0]);
        for (int i = 1; i < parts.length; ++i) {
            value /= Double.parseDouble(parts[i]);
        }
        return (float) value;
    }

    /**
     * Check that pieces of code are in the source.
     *
     * @param pieces The code to look for, spaced and with numbers written in any way.
     */
    public void assertHas(@NonNull String... pieces) {
        final String normalized = normalize(code);
        for (String piece : pieces) {
            assertTrue(
                    normalized.contains(normalize(piece)),
                    () -> name + " no longer has, so its Java copy may be out of step: " + piece);
        }
    }

    private static String normalize(String code) {
        return NUMBER.matcher(code)
                .replaceAll(
                        number -> {
                            final String exponent = number.group(2) == null ? "" : number.group(2);
                            return new BigDecimal(number.group(1) + exponent)
                                    .stripTrailingZeros()
                                    .toPlainString();
                        })
                .replaceAll("\\s+", "");
    }
}
