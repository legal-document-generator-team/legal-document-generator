package com.cceased.legaldocuments.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** Self-describing adaptive password hashes; never log input or encoded hashes. */
public final class PasswordHash {
    private static final int ITERATIONS = 600_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DUMMY = create("synthetic-unknown-account".toCharArray());

    private PasswordHash() { }

    public static String create(char[] password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2-sha256$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt)
                + "$" + Base64.getEncoder().encodeToString(derive(password, salt, ITERATIONS));
    }

    public static boolean verify(char[] password, String encoded) {
        boolean validFormat = true;
        String[] fields;
        byte[] salt;
        byte[] expected;
        int iterations;
        try {
            fields = encoded.split("\\$", -1);
            if (fields.length != 4 || !fields[0].equals("pbkdf2-sha256")) throw new IllegalArgumentException();
            iterations = Integer.parseInt(fields[1]);
            if (iterations < ITERATIONS || iterations > 2_000_000) throw new IllegalArgumentException();
            salt = Base64.getDecoder().decode(fields[2]);
            expected = Base64.getDecoder().decode(fields[3]);
            if (salt.length != 16 || expected.length != 32) throw new IllegalArgumentException();
        } catch (IllegalArgumentException | NullPointerException ex) {
            validFormat = false;
            fields = DUMMY.split("\\$");
            iterations = ITERATIONS;
            salt = Base64.getDecoder().decode(fields[2]);
            expected = Base64.getDecoder().decode(fields[3]);
        }
        byte[] actual = derive(password == null ? new char[0] : password, salt, iterations);
        boolean matches = MessageDigest.isEqual(actual, expected);
        Arrays.fill(actual, (byte) 0);
        return validFormat && password != null && password.length > 0 && matches;
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Password verification unavailable");
        } finally {
            spec.clearPassword();
        }
    }
}
