package dev.tkkr.moonbase.forge;

import dev.tkkr.moonbase.minecraft.NativePlaceholderProtocol;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PlaceholderProtocolTest {
    private static final UUID REQUEST_ID = UUID.fromString("6ef0c1ea-e13a-4ba9-9ec4-e97dd91f129d");

    @Test
    void decodesVelocityRequest() throws IOException {
        assertEquals(REQUEST_ID, NativePlaceholderProtocol.requestId(request()));
    }

    @Test
    void rejectsUnknownProtocolVersionOrKind() {
        assertThrows(IOException.class, () -> NativePlaceholderProtocol.requestId(new byte[] {2, 0}));
        assertThrows(IOException.class, () -> NativePlaceholderProtocol.requestId(new byte[] {1, 1}));
    }

    @Test
    void encodesPresentItemResponse() throws IOException {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(
                NativePlaceholderProtocol.itemResponse(
                        REQUEST_ID, true, "minecraft:diamond", 3, "Diamond")))) {
            assertHeader(input);
            assertTrue(input.readBoolean());
            assertEquals("minecraft:diamond", input.readUTF());
            assertEquals(3, input.readInt());
            assertEquals("Diamond", input.readUTF());
        }
    }

    @Test
    void encodesEmptyItemResponseWithoutItemFields() throws IOException {
        byte[] response = NativePlaceholderProtocol.itemResponse(REQUEST_ID, false, "", 0, "");
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(response))) {
            assertHeader(input);
            assertFalse(input.readBoolean());
            assertEquals(0, input.available());
        }
    }

    @Test
    void encodesCoordinateResponse() throws IOException {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(
                NativePlaceholderProtocol.coordinateResponse(
                        REQUEST_ID, 55, 77, -103, "minecraft:overworld")))) {
            assertHeader(input);
            assertEquals(55, input.readInt());
            assertEquals(77, input.readInt());
            assertEquals(-103, input.readInt());
            assertEquals("minecraft:overworld", input.readUTF());
        }
    }

    private static byte[] request() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(1);
            output.writeByte(0);
            output.writeLong(REQUEST_ID.getMostSignificantBits());
            output.writeLong(REQUEST_ID.getLeastSignificantBits());
        }
        return bytes.toByteArray();
    }

    private static void assertHeader(DataInputStream input) throws IOException {
        assertEquals(1, input.readUnsignedByte());
        assertEquals(1, input.readUnsignedByte());
        assertEquals(REQUEST_ID.getMostSignificantBits(), input.readLong());
        assertEquals(REQUEST_ID.getLeastSignificantBits(), input.readLong());
    }
}
