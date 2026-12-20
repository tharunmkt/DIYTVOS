package com.techgenius.tvoslauncher.present;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;

/**
 * Browser pairing: a 6-digit PIN shown on the TV is exchanged once
 * for a bearer token the browser keeps. The PIN changes each time the launcher process starts.
 * Includes rate-limiting (max 5 failed attempts) and 15-minute lockout protection against brute-force attacks.
 */
final class Pairing {
    private final SharedPreferences prefs;
    final String pin;

    static final int MAX_FAILED_ATTEMPTS = 5;
    static final long LOCKOUT_DURATION_MS = 15 * 60 * 1000L; // 15 minutes = 900 seconds
    static final int MAX_BROWSERS = 20;

    private int failedAttempts = 0;
    private long lockoutUntilMs = 0L;

    static final class PairResult {
        enum Status { SUCCESS, INVALID_PIN, LOCKED_OUT }
        final Status status;
        final String token;
        final long retryAfterSeconds;

        PairResult(Status status, String token, long retryAfterSeconds) {
            this.status = status;
            this.token = token;
            this.retryAfterSeconds = retryAfterSeconds;
        }
    }

    Pairing(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences("present_pairing", Context.MODE_PRIVATE);
        pin = String.format(Locale.US, "%06d", new SecureRandom().nextInt(1_000_000));
        failedAttempts = prefs.getInt("failed_attempts", 0);
        lockoutUntilMs = prefs.getLong("lockout_until_ms", 0L);
    }

    /**
     * Checks if pairing is currently locked out due to too many failed attempts.
     */
    synchronized boolean isLockedOut() {
        long now = System.currentTimeMillis();
        if (now < lockoutUntilMs) {
            return true;
        }
        if (lockoutUntilMs > 0L) {
            lockoutUntilMs = 0L;
            failedAttempts = 0;
            saveLockoutState();
        }
        return false;
    }

    /**
     * Returns remaining lockout duration in seconds.
     */
    synchronized long getLockoutRemainingSeconds() {
        long now = System.currentTimeMillis();
        if (now < lockoutUntilMs) {
            return Math.max(1L, (lockoutUntilMs - now) / 1000L);
        }
        return 0L;
    }

    private void saveLockoutState() {
        prefs.edit()
                .putInt("failed_attempts", failedAttempts)
                .putLong("lockout_until_ms", lockoutUntilMs)
                .apply();
    }

    /**
     * Attempts PIN pairing with brute-force rate-limiting protection.
     */
    synchronized PairResult pair(String candidate) {
        long now = System.currentTimeMillis();
        if (now < lockoutUntilMs) {
            long remainingSec = Math.max(1L, (lockoutUntilMs - now) / 1000L);
            return new PairResult(PairResult.Status.LOCKED_OUT, null, remainingSec);
        }

        if (candidate != null && candidate.trim().equals(pin)) {
            failedAttempts = 0;
            lockoutUntilMs = 0L;
            saveLockoutState();

            String token = UUID.randomUUID().toString() + UUID.randomUUID().toString();
            java.util.List<String> list = tokens();
            list.add(token);
            while (list.size() > MAX_BROWSERS) list.remove(0);
            prefs.edit().putString("admin_tokens", android.text.TextUtils.join(",", list)).remove("admin_token").apply();
            return new PairResult(PairResult.Status.SUCCESS, token, 0L);
        }

        failedAttempts++;
        if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            lockoutUntilMs = now + LOCKOUT_DURATION_MS;
            saveLockoutState();
            return new PairResult(PairResult.Status.LOCKED_OUT, null, LOCKOUT_DURATION_MS / 1000L);
        }

        saveLockoutState();
        return new PairResult(PairResult.Status.INVALID_PIN, null, 0L);
    }

    /** Paired tokens, oldest first. */
    private java.util.List<String> tokens() {
        java.util.List<String> list = new java.util.ArrayList<>();
        String saved = prefs.getString("admin_tokens", "");
        for (String t : saved.split(",")) if (!t.isEmpty()) list.add(t);
        String legacy = prefs.getString("admin_token", null);
        if (legacy != null && !list.contains(legacy)) list.add(0, legacy);
        return list;
    }

    boolean valid(String token) {
        if (token == null || token.isEmpty()) return false;
        boolean ok = false;
        // Constant-time comparison against every paired browser.
        for (String expected : tokens()) ok |= MessageDigest.isEqual(token.getBytes(), expected.getBytes());
        return ok;
    }
}
