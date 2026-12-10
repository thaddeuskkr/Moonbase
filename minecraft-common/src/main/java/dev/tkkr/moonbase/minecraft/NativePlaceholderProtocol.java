package dev.tkkr.moonbase.minecraft;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

public final class NativePlaceholderProtocol {
    private static final int VERSION = 1;
    private static final int REQUEST = 0;
    private static final int RESPONSE = 1;

    private NativePlaceholderProtocol() {
    }

    public static UUID requestId(byte[] data) throws IOException {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(data))) {
            if (input.readUnsignedByte() != VERSION || input.readUnsignedByte() != REQUEST) {
                throw new IOException("Unsupported placeholder request");
            }
            return new UUID(input.readLong(), input.readLong());
        }
    }

    public static byte[] itemResponse(
            UUID requestId,
            boolean present,
            String itemId,
            int amount,
            String itemName
    ) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            writeHeader(output, requestId);
            output.writeBoolean(present);
            if (present) {
                output.writeUTF(itemId);
                output.writeInt(amount);
                output.writeUTF(itemName);
            }
        }
        return bytes.toByteArray();
    }

    public static byte[] coordinateResponse(
            UUID requestId,
            int x,
            int y,
            int z,
            String world
    ) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            writeHeader(output, requestId);
            output.writeInt(x);
            output.writeInt(y);
            output.writeInt(z);
            output.writeUTF(world);
        }
        return bytes.toByteArray();
    }

    private static void writeHeader(DataOutputStream output, UUID requestId) throws IOException {
        output.writeByte(VERSION);
        output.writeByte(RESPONSE);
        output.writeLong(requestId.getMostSignificantBits());
        output.writeLong(requestId.getLeastSignificantBits());
    }
}
