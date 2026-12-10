package dev.tkkr.moonbase.placeholder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

public final class PlaceholderProtocol {
    // Version 1 of moonbase:coords carries coordinates. Older proxies already intercept this
    // channel and discard client-origin packets, even if they do not understand version 2.
    private static final int VERSION = 2;
    private static final int REQUEST = 0;
    private static final int RESPONSE = 1;
    private static final int MAX_PACKET_BYTES = 24_000;
    public static final int MAX_TOKENS = 16;
    public static final int MAX_VALUE_LENGTH = 4_096;

    private PlaceholderProtocol() {
    }

    public static boolean matches(byte[] data) {
        return data.length > 0 && data[0] == VERSION;
    }

    public static byte[] request(UUID id, Iterable<PlaceholderToken> tokens) {
        List<PlaceholderToken> entries = new ArrayList<>();
        tokens.forEach(entries::add);
        if (entries.size() > MAX_TOKENS) {
            throw new IllegalArgumentException("Too many placeholder tokens");
        }
        return packet(id, REQUEST, entries.size(), output -> {
            for (PlaceholderToken entry : entries) {
                output.writeUTF(entry.text());
            }
        });
    }

    public static byte[] resolve(byte[] data, Function<PlaceholderToken, String> resolver) throws IOException {
        try (DataInputStream input = input(data, REQUEST)) {
            UUID id = requestId(input);
            int count = count(input);
            Map<String, PlaceholderToken> tokens = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                PlaceholderToken token = readToken(input);
                if (tokens.putIfAbsent(token.text(), token) != null) {
                    throw new IOException("Duplicate placeholder token");
                }
            }
            requireEnd(input);

            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int resolved = 0;
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                for (PlaceholderToken token : tokens.values()) {
                    String value;
                    try {
                        value = resolver.apply(token);
                    } catch (RuntimeException | LinkageError unavailable) {
                        continue;
                    }
                    // Modified UTF-8 uses at most three bytes per Java char.
                    if (value == null || value.length() > MAX_VALUE_LENGTH
                            || bytes.size() + (token.text().length() + value.length()) * 3 + 23
                            > MAX_PACKET_BYTES) {
                        continue;
                    }
                    output.writeUTF(token.text());
                    output.writeUTF(value);
                    resolved++;
                }
            }
            return packet(id, RESPONSE, resolved, bytes::writeTo);
        }
    }

    public static Response readResponse(byte[] data) throws IOException {
        try (DataInputStream input = input(data, RESPONSE)) {
            UUID id = requestId(input);
            int count = count(input);
            Map<String, String> values = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                PlaceholderToken token = readToken(input);
                String value = input.readUTF();
                if (value.length() > MAX_VALUE_LENGTH || values.putIfAbsent(token.text(), value) != null) {
                    throw new IOException("Invalid placeholder result");
                }
            }
            requireEnd(input);
            return new Response(id, values);
        }
    }

    private static DataInputStream input(byte[] data, int type) throws IOException {
        if (data.length < 19 || data.length > MAX_PACKET_BYTES || !matches(data) || data[1] != type) {
            throw new IOException("Unsupported placeholder packet");
        }
        return new DataInputStream(new ByteArrayInputStream(data, 2, data.length - 2));
    }

    private static int count(DataInputStream input) throws IOException {
        int count = input.readUnsignedByte();
        if (count > MAX_TOKENS) {
            throw new IOException("Too many placeholder tokens");
        }
        return count;
    }

    private static UUID requestId(DataInputStream input) throws IOException {
        return new UUID(input.readLong(), input.readLong());
    }

    private static PlaceholderToken readToken(DataInputStream input) throws IOException {
        PlaceholderToken token = PlaceholderToken.parse(input.readUTF());
        if (token == null) {
            throw new IOException("Invalid placeholder token");
        }
        return token;
    }

    private static void requireEnd(DataInputStream input) throws IOException {
        if (input.read() != -1) {
            throw new IOException("Trailing placeholder data");
        }
    }

    private static byte[] packet(UUID id, int type, int count, Writer writer) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(VERSION);
            output.writeByte(type);
            output.writeLong(id.getMostSignificantBits());
            output.writeLong(id.getLeastSignificantBits());
            output.writeByte(count);
            writer.write(output);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return bytes.toByteArray();
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream output) throws IOException;
    }

    public record Response(UUID requestId, Map<String, String> values) {
    }
}
