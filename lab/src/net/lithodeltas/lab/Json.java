package net.lithodeltas.lab;

import java.util.Base64;
import java.util.Collection;
import java.util.Map;

/**
 * Tiny JSON text builder (the lab has no external libraries).
 */
public final class Json {

    private final StringBuilder text = new StringBuilder();

    /**
     * Append a raw JSON fragment.
     *
     * Args:
     *     fragment
     *         Already valid JSON text.
     *
     * Returns:
     *     This builder.
     *
     * Side effects:
     *     Appends to the text.
     *
     * Raises:
     *     None
     */
    public Json raw(
            String fragment
    ) {
        text.append(fragment);
        return this;
    }

    /**
     * Append an object key (with a trailing colon).
     *
     * Args:
     *     name
     *         Key name.
     *
     * Returns:
     *     This builder.
     *
     * Side effects:
     *     Appends to the text.
     *
     * Raises:
     *     None
     */
    public Json key(
            String name
    ) {
        text.append(quote(name)).append(':');
        return this;
    }

    /**
     * Append any simple value: null, number, boolean, string, map or collection.
     *
     * Args:
     *     value
     *         Value to write.
     *
     * Returns:
     *     This builder.
     *
     * Side effects:
     *     Appends to the text.
     *
     * Raises:
     *     None
     */
    public Json value(
            Object value
    ) {
        text.append(encode(value));
        return this;
    }

    /**
     * Append bytes as a base64 string.
     *
     * Args:
     *     bytes
     *         Raw bytes.
     *
     * Returns:
     *     This builder.
     *
     * Side effects:
     *     Appends to the text.
     *
     * Raises:
     *     None
     */
    public Json base64(
            byte[] bytes
    ) {
        text.append('"').append(Base64.getEncoder().encodeToString(bytes)).append('"');
        return this;
    }

    /**
     * The finished text.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The JSON text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    @Override
    public String toString() {
        return text.toString();
    }

    /**
     * Encode a value as JSON.
     *
     * Args:
     *     value
     *         Null, Number, Boolean, CharSequence, Map or Collection.
     *
     * Returns:
     *     JSON text.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static String encode(
            Object value
    ) {
        if (value == null) {
            return "null";
        }

        if (value instanceof Number number) {
            double asDouble = number.doubleValue();

            if (Double.isNaN(asDouble) || Double.isInfinite(asDouble)) {
                return "null";
            }

            return number.toString();
        }

        if (value instanceof Boolean) {
            return value.toString();
        }

        if (value instanceof Map<?, ?> map) {
            StringBuilder builder = new StringBuilder("{");
            boolean first = true;

            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    builder.append(',');
                }

                builder.append(quote(String.valueOf(entry.getKey()))).append(':').append(encode(entry.getValue()));
                first = false;
            }

            return builder.append('}').toString();
        }

        if (value instanceof Collection<?> collection) {
            StringBuilder builder = new StringBuilder("[");
            boolean first = true;

            for (Object item : collection) {
                if (!first) {
                    builder.append(',');
                }

                builder.append(encode(item));
                first = false;
            }

            return builder.append(']').toString();
        }

        return quote(value.toString());
    }

    /**
     * Quote and escape a string.
     *
     * Args:
     *     raw
     *         Text to quote.
     *
     * Returns:
     *     The JSON string literal.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    public static String quote(
            String raw
    ) {
        StringBuilder builder = new StringBuilder("\"");

        for (char character : raw.toCharArray()) {
            switch (character) {
                case '"' -> builder.append("\\\"");
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> {
                    if (character < 0x20) {
                        builder.append(String.format("\\u%04x", (int) character));
                    } else {
                        builder.append(character);
                    }
                }
            }
        }

        return builder.append('"').toString();
    }
}
