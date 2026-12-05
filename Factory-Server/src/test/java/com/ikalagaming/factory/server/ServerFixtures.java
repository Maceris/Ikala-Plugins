package com.ikalagaming.factory.server;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.networking.base.Connection;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.ChatMessage;
import com.ikalagaming.permissions.PermissionDefault;
import com.ikalagaming.permissions.PermissionPlugin;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** What the server tests share: a client that records what it is sent, and the plugin's nodes. */
final class ServerFixtures {
    /** The plugin's permission nodes, on the test class path. */
    static final String PERMISSIONS_FILE = "/permissions.yml";

    /** A local client that records what the server sends it. */
    static final class Recorder implements Connection {
        /** Everything sent, in order. */
        final List<Request> sent = new CopyOnWriteArrayList<>();

        @Override
        public void connect() {}

        @Override
        public void disconnect() {}

        @Override
        public boolean isLocal() {
            return true;
        }

        @Override
        public void receive(Request request) {}

        @Override
        public void send(Request request) {
            sent.add(request);
        }

        /**
         * How many requests of a type were sent.
         *
         * @param type The type.
         * @return The count.
         */
        long count(Class<?> type) {
            return sent.stream().filter(type::isInstance).count();
        }

        /**
         * The chat lines sent, as plain text.
         *
         * @return The lines.
         */
        List<String> chat() {
            return sent.stream()
                    .filter(ChatMessage.class::isInstance)
                    .map(message -> ((ChatMessage) message).text().plain())
                    .toList();
        }

        /**
         * The last chat line sent.
         *
         * @return The line.
         */
        ChatText last() {
            for (int i = sent.size() - 1; i >= 0; --i) {
                if (sent.get(i) instanceof ChatMessage message) {
                    return message.text();
                }
            }
            throw new AssertionError("No chat sent");
        }
    }

    /**
     * Declare the plugin's permission nodes, as it does when enabled.
     *
     * @param owner Who declares them, so {@link #forgetPermissions(String)} can remove them.
     * @throws IOException If the nodes can't be read.
     */
    static void declarePermissions(String owner) throws IOException {
        try (InputStream in = ServerFixtures.class.getResourceAsStream(PERMISSIONS_FILE)) {
            final Map<?, ?> nodes = new Yaml().load(in);
            PermissionPlugin.getRegistry().registerAll(owner, nodes, PermissionDefault.OP);
        }
    }

    /**
     * Forget the nodes {@link #declarePermissions(String)} declared.
     *
     * @param owner Who declared them.
     */
    static void forgetPermissions(String owner) {
        PermissionPlugin.getRegistry().removeAllOwnedBy(owner);
    }

    private ServerFixtures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
