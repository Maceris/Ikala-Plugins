package com.ikalagaming.content.kvt;

import com.ikalagaming.content.ContentStrings;
import com.ikalagaming.content.kvt.KVTParser.ArrayContext;
import com.ikalagaming.content.kvt.KVTParser.CompilationUnitContext;
import com.ikalagaming.content.kvt.KVTParser.EntryContext;
import com.ikalagaming.content.kvt.KVTParser.LiteralContext;
import com.ikalagaming.content.kvt.KVTParser.NodeContext;
import com.ikalagaming.content.kvt.KVTParser.ValueContext;
import com.ikalagaming.scripting.ParserErrorListener;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.antlr.v4.runtime.BufferedTokenStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.TokenStream;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Utilities for converting a tree to and from a string format.
 *
 * @author Ches Burks
 */
@Slf4j
public class TreeStringSerialization {

    /** Matches keys that do not require escaping. */
    static final Pattern NORMAL_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_\\-\\.\\+]+$");

    /**
     * Matches keys that the lexer would read as a whole integer, floating point or boolean literal
     * instead of an identifier, so they must be quoted. This mirrors KVTLexer.g4, where those rules
     * come before Identifier and win ties.
     */
    static final Pattern LITERAL_KEY_PATTERN =
            Pattern.compile(
                    "^(?:true|false"
                            // Integer
                            + "|[+-]?[0-9]+[bBlLsS]?"
                            // Floating point, with a digit before the point
                            + "|[+-]?[0-9]+\\.[0-9]*(?:[eE][+-]?[0-9]+)?[fFdD]?"
                            // Floating point starting with the point
                            + "|[+-]?\\.[0-9]+(?:[eE][+-]?[0-9]+)?[fFdD]?"
                            // Floating point with an exponent or suffix but no point
                            + "|[+-]?[0-9]+(?:[eE][+-]?[0-9]+)[fFdD]?"
                            + "|[+-]?[0-9]+[fFdD]"
                            // Not a number and the infinities
                            + "|[+-]?(?:NaN|Infinity)[fFdD]?)$");

    /**
     * Handle the parsing of a character stream.
     *
     * @param input The input stream.
     * @return The corresponding runtime.
     */
    public static Optional<Node> fromString(String input) {
        // Generate parse tree
        ParserErrorListener errorListener = new ParserErrorListener();

        KVTLexer lexer = new KVTLexer(CharStreams.fromString(input));
        lexer.removeErrorListeners();
        lexer.addErrorListener(errorListener);
        TokenStream tokenStream = new BufferedTokenStream(lexer);
        KVTParser parser = new KVTParser(tokenStream);
        parser.removeErrorListeners();
        parser.addErrorListener(errorListener);

        CompilationUnitContext context = parser.compilationUnit();
        if (errorListener.getErrorCount() > 0) {
            return Optional.empty();
        }

        Node root = new Node();

        try {
            TreeStringSerialization.processNodeContext(root, context.node());
        } catch (IllegalArgumentException e) {
            // Like a number too big for its type. Leaving out the value, or what follows it, would
            // pass for a file that never had them
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "NODE_INVALID_FORMAT",
                            ContentStrings.bundle(),
                            String.valueOf(e.getMessage())));
            return Optional.empty();
        }

        return Optional.of(root);
    }

    /**
     * Process a floating point value (float, double).
     *
     * @param root The node that we are adding the literal node to.
     * @param key The key for this node.
     * @param valueText The text of the value we are turning into a floating point.
     */
    private static void processFloatingPoint(Node root, String key, final String valueText) {
        if (valueText.endsWith("f") || valueText.endsWith("F")) {
            root.addFloat(key, Float.parseFloat(valueText.substring(0, valueText.length() - 1)));
            return;
        }
        if (valueText.endsWith("d") || valueText.endsWith("D")) {
            root.addDouble(key, Double.parseDouble(valueText.substring(0, valueText.length() - 1)));
            return;
        }
        root.addDouble(key, Double.parseDouble(valueText));
    }

    /**
     * Process an integral value (byte, short, int, long).
     *
     * @param root The node that we are adding the literal node to.
     * @param key The key for this node.
     * @param valueText The text of the value we are turning into an integer.
     */
    private static void processInteger(Node root, String key, final String valueText) {
        if (valueText.endsWith("b") || valueText.endsWith("B")) {
            root.addByte(key, Byte.parseByte(valueText.substring(0, valueText.length() - 1)));
            return;
        }
        if (valueText.endsWith("s") || valueText.endsWith("S")) {
            root.addShort(key, Short.parseShort(valueText.substring(0, valueText.length() - 1)));
            return;
        }
        if (valueText.endsWith("l") || valueText.endsWith("L")) {
            root.addLong(key, Long.parseLong(valueText.substring(0, valueText.length() - 1)));
            return;
        }
        root.addInteger(key, Integer.parseInt(valueText));
    }

    /**
     * Process a literal and store it in the root.
     *
     * @param root The node that we are adding the literal node to.
     * @param key The key for this node.
     * @param context The parse tree information for the node we are processing.
     */
    private static void processLiteral(
            @NonNull Node root, @NonNull String key, @NonNull LiteralContext context) {
        final String valueText = context.getText();
        if (context.IntegerLiteral() != null) {
            TreeStringSerialization.processInteger(root, key, valueText);
            return;
        }
        if (context.FloatingPointLiteral() != null) {
            TreeStringSerialization.processFloatingPoint(root, key, valueText);
            return;
        }
        if (context.BooleanLiteral() != null) {
            root.addBoolean(key, Boolean.parseBoolean(valueText));
            return;
        }
        if (context.StringLiteral() != null) {
            root.addString(key, TreeStringSerialization.trimQuotes(valueText));
            return;
        }
        throw new IllegalArgumentException();
    }

    /**
     * Process an ArrayNode and store the contents in the given parent node.
     *
     * @param root The node that we are adding the array node to.
     * @param key The key for this node.
     * @param context The parse tree information for the node we are processing.
     */
    private static void processNodeArray(
            @NonNull Node root, @NonNull String key, @NonNull ArrayContext context) {

        List<ValueContext> values;
        if (context.arrayElements() == null || context.arrayElements().value() == null) {
            values = new ArrayList<>();
        } else {
            values = context.arrayElements().value();
        }

        char typeIndicator = context.ArrayPrefix().getText().charAt(0);
        NodeType type = NodeType.fromArrayLietter(typeIndicator);

        switch (type) {
            case BOOLEAN, BYTE, DOUBLE, FLOAT, INTEGER, LONG, NODE, SHORT, STRING ->
                    throw new IllegalArgumentException();
            case BOOLEAN_ARRAY ->
                    root.addBooleanArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Boolean::parseBoolean)
                                    .toList());
            case BYTE_ARRAY ->
                    root.addByteArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Byte::parseByte)
                                    .toList());
            case DOUBLE_ARRAY ->
                    root.addDoubleArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Double::parseDouble)
                                    .toList());
            case FLOAT_ARRAY ->
                    root.addFloatArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Float::parseFloat)
                                    .toList());
            case INTEGER_ARRAY ->
                    root.addIntegerArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Integer::parseInt)
                                    .toList());
            case LONG_ARRAY ->
                    root.addLongArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Long::parseLong)
                                    .toList());
            case SHORT_ARRAY ->
                    root.addShortArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(Short::parseShort)
                                    .toList());
            case NODE_ARRAY -> {
                root.addNodeArray(key);
                List<Node> list = root.getNodeArray(key);
                for (ValueContext entry : values) {
                    Node node = new Node();
                    list.add(node);
                    TreeStringSerialization.processNodeContext(node, entry.node());
                }
            }
            case STRING_ARRAY ->
                    root.addStringArray(
                            key,
                            values.stream()
                                    .map(ValueContext::getText)
                                    .map(TreeStringSerialization::trimQuotes)
                                    .toList());
        }
    }

    /**
     * Process a node recursively.
     *
     * @param root The node we are processing and adding contents to.
     * @param context The context of the node we are processing.
     * @throws IllegalArgumentException If a value can't be read as its type.
     */
    private static void processNodeContext(@NonNull Node root, @NonNull NodeContext context) {
        if (context.entryList() == null) {
            return;
        }
        final int size = context.entryList().entry().size();
        for (int i = 0; i < size; ++i) {
            EntryContext entry = context.entryList().entry(i);

            String keyText = TreeStringSerialization.trimQuotes(entry.key().getText());

            if (entry.value().literal() != null) {
                TreeStringSerialization.processLiteral(root, keyText, entry.value().literal());
            } else if (entry.value().array() != null) {
                TreeStringSerialization.processNodeArray(root, keyText, entry.value().array());
            } else if (entry.value().node() != null) {
                Node child = new Node();
                root.addNode(keyText, child);
                TreeStringSerialization.processNodeContext(child, entry.value().node());
            } else {
                throw new IllegalArgumentException(entry.getText());
            }
        }
    }

    /**
     * Convert a tree to a string.
     *
     * @param tree The tree to convert.
     * @return The string version.
     */
    public static String toString(final @NonNull KVT tree) {
        return tree.toString();
    }

    /**
     * Remove (a single set of) quotes from the ends of text, if they are there.
     *
     * @param text The string, which may or may not be surrounded by double quotes.
     * @return The string without quotes on the outside.
     */
    static String trimQuotes(final @NonNull String text) {
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            return TreeStringSerialization.unescape(text.substring(1, text.length() - 1));
        }
        return text;
    }

    /**
     * Text as a quoted string literal, with the characters the lexer can't take bare escaped.
     *
     * @param text The text.
     * @return The literal, quotes included.
     */
    static String quote(final @NonNull String text) {
        final StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); ++i) {
            final char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }

    /**
     * A string literal's text with its escapes read, the reverse of {@link #quote}.
     *
     * @param text The text between the quotes.
     * @return The string.
     */
    static String unescape(final @NonNull String text) {
        if (text.indexOf('\\') < 0) {
            return text;
        }
        final StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ++i) {
            final char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) {
                out.append(c);
                continue;
            }
            final char next = text.charAt(++i);
            out.append(
                    switch (next) {
                        case 'b' -> '\b';
                        case 't' -> '\t';
                        case 'n' -> '\n';
                        case 'f' -> '\f';
                        case 'r' -> '\r';
                        default -> next;
                    });
        }
        return out.toString();
    }

    /** Private constructor so that this class is not instantiated. */
    private TreeStringSerialization() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
