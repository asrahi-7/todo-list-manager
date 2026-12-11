package com.nova.todomanager.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Small shared helpers for the password-recovery system
 * (security question + 8-digit recovery code + reset tokens).
 */
public final class SecurityUtil {

    private SecurityUtil() {
    }

    /**
     * Answers are compared case-insensitively: "Blue", " blue "
     * and "BLUE" are the same answer. Normalising before hashing
     * (and before checking) keeps that rule in one place.
     */
    public static String normalizeAnswer(String answer) {
        if (answer == null) {
            return "";
        }
        return answer.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** A random 8-digit numeric code, e.g. "04172596" (leading zeros kept). */
    public static String generateRecoveryCode(SecureRandom random) {
        return String.format(Locale.ROOT, "%08d", random.nextInt(100_000_000));
    }

    /** A random single-use reset token (64 hex characters). */
    public static String generateResetToken(SecureRandom random) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * SHA-256 hash of a reset token. Tokens are high-entropy random
     * values, so a fast hash is safe for lookup; only the hash is
     * stored in the database.
     */
    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
