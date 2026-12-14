package us.crafties.allinone;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Turns a JSON document into a single copy-pasteable code and back:
 * "aio1." + base64url(raw deflate(JSON)). The web editor speaks the same format.
 */
public final class EditorCodec {
    public static final String PREFIX = "aio1.";
    private static final int MAX_CODE_CHARS = 200_000;
    private static final int MAX_JSON_BYTES = 1_000_000;

    private EditorCodec() {}

    public static String encode(String json) {
        byte[] input = json.getBytes(StandardCharsets.UTF_8);
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(input);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                out.write(buf, 0, n);
            }
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
        } finally {
            deflater.end();
        }
    }

    /** @throws IllegalArgumentException with a player-readable message if the code is bad */
    public static String decode(String code) {
        String trimmed = code.trim();
        if (!trimmed.startsWith(PREFIX)) {
            throw new IllegalArgumentException(Lang.raw("error.editor.not_code", "prefix", PREFIX));
        }
        if (trimmed.length() > MAX_CODE_CHARS) {
            throw new IllegalArgumentException(Lang.raw("error.editor.too_long"));
        }
        byte[] compressed;
        try {
            compressed = Base64.getUrlDecoder().decode(trimmed.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(Lang.raw("error.editor.damaged"));
        }
        // Raw inflate wants one extra byte of input on some JDKs.
        byte[] padded = new byte[compressed.length + 1];
        System.arraycopy(compressed, 0, padded, 0, compressed.length);

        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(padded);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!inflater.finished()) {
                int n = inflater.inflate(buf);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IllegalArgumentException(Lang.raw("error.editor.incomplete"));
                }
                out.write(buf, 0, n);
                if (out.size() > MAX_JSON_BYTES) {
                    throw new IllegalArgumentException(Lang.raw("error.editor.too_big"));
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (DataFormatException e) {
            throw new IllegalArgumentException(Lang.raw("error.editor.damaged"));
        } finally {
            inflater.end();
        }
    }
}
