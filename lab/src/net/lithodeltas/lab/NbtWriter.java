package net.lithodeltas.lab;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Minimal writer for Minecraft's NBT format (gzip-compressed), enough for structure files.
 *
 * Values are written from plain Java objects:
 *     Integer -> TAG_Int, String -> TAG_String, Map -> TAG_Compound (keeps map order),
 *     List -> TAG_List (element type taken from the first element; empty lists are TAG_End),
 *     int[] -> TAG_List of TAG_Int (used for "pos" and "size").
 */
public final class NbtWriter {

    private static final int TAG_END = 0;
    private static final int TAG_INT = 3;
    private static final int TAG_STRING = 8;
    private static final int TAG_LIST = 9;
    private static final int TAG_COMPOUND = 10;

    /**
     * Not instantiable.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private NbtWriter() {
    }

    /**
     * Encode a root compound as gzip-compressed NBT.
     *
     * Args:
     *     root
     *         The root compound's contents.
     *
     * Returns:
     *     The compressed bytes.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IOException
     *         When encoding fails.
     *     IllegalArgumentException
     *         When a value has an unsupported type.
     */
    public static byte[] gzip(
            Map<String, Object> root
    ) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (OutputStream zipped = new GZIPOutputStream(bytes);
             DataOutputStream out = new DataOutputStream(zipped)) {
            out.writeByte(TAG_COMPOUND);
            out.writeUTF("");
            writeCompoundBody(out, root);
        }

        return bytes.toByteArray();
    }

    /**
     * Write the entries of a compound followed by TAG_End.
     *
     * Args:
     *     out
     *         Output stream.
     *     compound
     *         Entries to write.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes to the stream.
     *
     * Raises:
     *     IOException
     *         When writing fails.
     */
    private static void writeCompoundBody(
            DataOutputStream out,
            Map<String, Object> compound
    ) throws IOException {
        for (Map.Entry<String, Object> entry : compound.entrySet()) {
            out.writeByte(tagOf(entry.getValue()));
            writeName(out, entry.getKey());
            writePayload(out, entry.getValue());
        }

        out.writeByte(TAG_END);
    }

    /**
     * Write one value's payload (without type or name).
     *
     * Args:
     *     out
     *         Output stream.
     *     value
     *         The value.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes to the stream.
     *
     * Raises:
     *     IOException
     *         When writing fails.
     */
    @SuppressWarnings("unchecked")
    private static void writePayload(
            DataOutputStream out,
            Object value
    ) throws IOException {
        if (value instanceof Integer number) {
            out.writeInt(number);
        } else if (value instanceof String text) {
            writeName(out, text);
        } else if (value instanceof Map<?, ?> map) {
            writeCompoundBody(out, (Map<String, Object>) map);
        } else if (value instanceof int[] numbers) {
            out.writeByte(TAG_INT);
            out.writeInt(numbers.length);

            for (int number : numbers) {
                out.writeInt(number);
            }
        } else if (value instanceof List<?> list) {
            int elementTag = list.isEmpty() ? TAG_END : tagOf(list.get(0));

            out.writeByte(elementTag);
            out.writeInt(list.size());

            for (Object element : list) {
                writePayload(out, element);
            }
        } else {
            throw new IllegalArgumentException("Unsupported NBT value: " + value);
        }
    }

    /**
     * NBT tag id for a Java value.
     *
     * Args:
     *     value
     *         The value.
     *
     * Returns:
     *     The tag id.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When the type is unsupported.
     */
    private static int tagOf(
            Object value
    ) {
        if (value instanceof Integer) {
            return TAG_INT;
        }

        if (value instanceof String) {
            return TAG_STRING;
        }

        if (value instanceof Map<?, ?>) {
            return TAG_COMPOUND;
        }

        if (value instanceof int[] || value instanceof List<?>) {
            return TAG_LIST;
        }

        throw new IllegalArgumentException("Unsupported NBT value: " + value);
    }

    /**
     * Write a string as NBT expects (unsigned length + modified UTF-8; plain UTF-8 here
     * because all names used are ASCII).
     *
     * Args:
     *     out
     *         Output stream.
     *     text
     *         The text.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Writes to the stream.
     *
     * Raises:
     *     IOException
     *         When writing fails.
     */
    private static void writeName(
            DataOutputStream out,
            String text
    ) throws IOException {
        byte[] encoded = text.getBytes(StandardCharsets.UTF_8);

        out.writeShort(encoded.length);
        out.write(encoded);
    }
}
