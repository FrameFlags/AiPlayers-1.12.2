package asd.itamio.aiplayers;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Decrypts the API-key blob embedded in the jar. Never logs secret values. */
public final class SecretStore {
    private static final String PROPERTY = "aiplayers.key";
    private static final String RESOURCE = "/assets/aiplayers/keys.enc";

    private static String lastError = "not attempted";

    public static String lastError() {
        return lastError;
    }

    public static String get(String field) {
        String passphrase = System.getProperty(PROPERTY, "aiplayers-enc-2026");
        if (passphrase == null || passphrase.isEmpty()) return null;
        try {
            byte[] data;
            try (InputStream in = SecretStore.class.getResourceAsStream(RESOURCE)) {
                if (in == null) { lastError = "resource missing"; return null; }
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                data = out.toByteArray();
            }
            byte[] key = MessageDigest.getInstance("SHA-256")
                    .digest(passphrase.getBytes(StandardCharsets.UTF_8));
            byte[] iv = new byte[16];
            System.arraycopy(data, 0, iv, 0, 12);
            byte[] cipherText = new byte[data.length - 16];
            System.arraycopy(data, 12, cipherText, 0, cipherText.length);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            String json = new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
            int idx = json.indexOf("\"" + field + "\"");
            if (idx < 0) return null;
            int colon = json.indexOf(':', idx + field.length() + 2);
            int start = json.indexOf('"', colon + 1);
            int end = json.indexOf('"', start + 1);
            return start < 0 || end < 0 ? null : json.substring(start + 1, end);
        } catch (Exception e) {
            lastError = e.getClass().getSimpleName() + ":" + e.getMessage();
            System.out.println("[AiPlayers] Encrypted key blob could not be decrypted: " + lastError);
            return null;
        }
    }
}
