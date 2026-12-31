package com.ikalagaming.content.yaml;

import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.resolver.Resolver;

import java.util.regex.Pattern;

/**
 * Takes nearly everything in a YAML file for text. Only {@code true}, {@code false}, numbers and
 * nothing at all are something else, so that nobody has to know that {@code no} or {@code 12:30}
 * usually are too.
 */
public final class PlainResolver extends Resolver {
    @Override
    protected void addImplicitResolvers() {
        addImplicitResolver(Tag.BOOL, Pattern.compile("true|false"), "tf");
        addImplicitResolver(Tag.INT, Pattern.compile("[-+]?(?:0|[1-9]\\d*)"), "-+0123456789");
        addImplicitResolver(
                Tag.FLOAT, Pattern.compile("[-+]?(?:0|[1-9]\\d*)\\.\\d+"), "-+0123456789");
        addImplicitResolver(Tag.NULL, Pattern.compile("~|null|"), "~n\0");
        addImplicitResolver(Tag.NULL, Pattern.compile("^$"), null);
    }
}
