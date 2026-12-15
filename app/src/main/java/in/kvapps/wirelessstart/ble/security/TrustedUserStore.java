package in.kvapps.wirelessstart.ble.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.enums.BleAuthPacket;

@Singleton
public class TrustedUserStore {
    private static final String TAG = "TrustedUserStore";
    private static final String PREFS_NAME = "wireless_start_auth_slots";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "WirelessStartHmacSlotKey_v1";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String HMAC_SHA256_ALGORITHM = "HmacSHA256";
    private static final String PREFIX_CRED = "cred_";
    private static final String PREFIX_ACTIVE_USER = "active_user_";
    private static final int GCM_TAG_BITS = 128;

    private static final byte[] AUTH_CHALLENGE_PREFIX =
            BleAuthPacket.AUTH_CHALLENGE.getWireBytes();
    private static final byte[] AUTH_RESP_PREFIX =
            BleAuthPacket.AUTH_RESP.getWireBytes();

    private final SharedPreferences prefs;

    public static class AuthSlotCredential {
        public final String vehicleId;
        public final String macAddress;
        public final String userEmail;
        public final int slotId;
        public final int role;
        public final String secretHex;

        public AuthSlotCredential(@NonNull String vehicleId,
                                  @NonNull String macAddress,
                                  @Nullable String userEmail,
                                  int slotId,
                                  int role,
                                  @NonNull String secretHex) {
            this.vehicleId = vehicleId;
            this.macAddress = macAddress.toUpperCase(Locale.ROOT);
            this.userEmail = userEmail != null ? userEmail.trim().toLowerCase(Locale.ROOT) : "";
            this.slotId = slotId;
            this.role = role;
            this.secretHex = secretHex.toLowerCase(Locale.ROOT);
        }

        public byte[] getSecretBytes() {
            int len = secretHex.length();
            byte[] out = new byte[len / 2];
            for (int i = 0; i < len; i += 2) {
                out[i / 2] = (byte) ((Character.digit(secretHex.charAt(i), 16) << 4)
                        + Character.digit(secretHex.charAt(i + 1), 16));
            }
            return out;
        }
    }

    @Inject
    public TrustedUserStore(@NonNull @ApplicationContext Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Checks if {@code rawData} is an {@code AUTH_CHALLENGE:<nonce>} packet.
     * If so, computes HMAC-SHA256 over the nonce using the stored secret for {@code macAddress}
     * and returns the 43-byte {@code AUTH_RESP:<slotId><hmac32>} response packet.
     * Returns {@code null} if {@code rawData} is not a challenge packet or if no valid credential exists.
     */
    @Nullable
    public byte[] handleAuthChallengeIfPresent(@NonNull String macAddress, @Nullable String userEmail, @Nullable byte[] rawData) {
        if (rawData == null || rawData.length <= AUTH_CHALLENGE_PREFIX.length) {
            return null;
        }
        if (!startsWith(rawData, AUTH_CHALLENGE_PREFIX)) {
            return null;
        }

        AuthSlotCredential credential = getByMacAndEmail(macAddress, userEmail);
        if (credential == null || credential.slotId <= 0 || credential.slotId > 255) {
            Log.w(TAG, "No stored auth slot credential for MAC [" + macAddress + "]");
            return null;
        }

        byte[] secretBytes = null;
        byte[] nonce = Arrays.copyOfRange(rawData, AUTH_CHALLENGE_PREFIX.length, rawData.length);
        try {
            secretBytes = credential.getSecretBytes();
            if (secretBytes.length == 0) {
                Log.w(TAG, "Empty secret bytes for MAC [" + macAddress + "]");
                return null;
            }

            Mac mac = Mac.getInstance(HMAC_SHA256_ALGORITHM);
            mac.init(new SecretKeySpec(secretBytes, HMAC_SHA256_ALGORITHM));
            byte[] hmacTag = mac.doFinal(nonce);

            byte[] response = new byte[AUTH_RESP_PREFIX.length + 1 + hmacTag.length];
            System.arraycopy(AUTH_RESP_PREFIX, 0, response, 0, AUTH_RESP_PREFIX.length);
            response[AUTH_RESP_PREFIX.length] = (byte) (credential.slotId & 0xFF);
            System.arraycopy(hmacTag, 0, response, AUTH_RESP_PREFIX.length + 1, hmacTag.length);

            Log.d(TAG, "Computed AUTH_RESP for [" + macAddress + "] slotId=" + credential.slotId);
            return response;
        } catch (Exception e) {
            Log.e(TAG, "Failed to compute HMAC-SHA256 challenge response", e);
            return null;
        } finally {
            Arrays.fill(nonce, (byte) 0);
            if (secretBytes != null) {
                Arrays.fill(secretBytes, (byte) 0);
            }
        }
    }

    private static boolean startsWith(@NonNull byte[] data, @NonNull byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }

    public boolean saveTrustedSecret(@NonNull String vehicleId,
                                     @NonNull String macAddress,
                                     @Nullable String userEmail,
                                     int slotId,
                                     int role,
                                     @NonNull String secretHex) {
        try {
            String normalizedMac = normalizeMac(macAddress);
            String normalizedEmail = normalizeEmail(userEmail);
            String encryptedSecret = encryptString(secretHex.trim().toLowerCase(Locale.ROOT));

            JSONObject json = new JSONObject();
            json.put("vehicleId", vehicleId);
            json.put("mac", normalizedMac);
            json.put("userEmail", normalizedEmail);
            json.put("slotId", slotId);
            json.put("role", role);
            json.put("encSecret", encryptedSecret);

            String serialized = json.toString();
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(keyForMacAndEmail(normalizedMac, normalizedEmail), serialized)
                    .putString(keyForActiveUser(normalizedMac), normalizedEmail);

            return editor.commit();
        } catch (Exception e) {
            Log.e(TAG, "Failed to save encrypted slot secret", e);
            return false;
        }
    }

    /* removes one user's credential on that vehicle e.g. Revoking a user access */
    public void removeByMacAndEmail(@NonNull String macAddress, @Nullable String userEmail) {
        String normalizedMac = normalizeMac(macAddress);
        String normalizedEmail = normalizeEmail(userEmail);
        String credKey = keyForMacAndEmail(normalizedMac, normalizedEmail);
        String activeKey = keyForActiveUser(normalizedMac);

        SharedPreferences.Editor editor = prefs.edit().remove(credKey);
        if (normalizedEmail.equals(prefs.getString(activeKey, ""))) {
            editor.remove(activeKey);
        }
        editor.apply();
    }

    /* Removes all stored credentials; for all users, for that MAC vehicle e.g. Deleting the vehicle */
    public void removeByMac(@NonNull String macAddress) {
        String normalizedMac = normalizeMac(macAddress);
        String credPrefix = PREFIX_CRED + normalizedMac + "_";
        SharedPreferences.Editor editor = prefs.edit().remove(keyForActiveUser(normalizedMac));

        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(credPrefix)) {
                editor.remove(key);
            }
        }
        editor.apply();
    }

    public void clearAll() {
        prefs.edit().clear().apply();
    }

    @Nullable
    private AuthSlotCredential parseCredential(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject json = new JSONObject(raw);
            String encSecret = json.optString("encSecret", "");
            if (encSecret.isEmpty()) return null;

            String secretHex = decryptString(encSecret);
            if (secretHex == null || secretHex.isEmpty()) return null;

            AuthSlotCredential credential = new AuthSlotCredential(
                    json.optString("vehicleId", ""),
                    json.optString("mac", ""),
                    json.optString("userEmail", ""),
                    json.optInt("slotId", 0),
                    json.optInt("role", 0),
                    secretHex
            );
            Log.d(TAG, "Fetched HMAC secret for slotId=" + credential.slotId
                    + " mac=" + credential.macAddress
                    + " secretHex=" + credential.secretHex);
            return credential;
        } catch (JSONException e) {
            Log.e(TAG, "Corrupted slot credential record", e);
            return null;
        }
    }

    private String encryptString(@NonNull String plaintext) throws Exception {
        SecretKey key = getOrCreateAesKey();
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key);

        byte[] iv = cipher.getIV(); // Generated randomly by Keystore/Cipher
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        String ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP);
        String ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP);
        return ivB64 + ":" + ctB64;
    }

    @Nullable
    private String decryptString(@NonNull String payload) {
        try {
            String[] parts = payload.split(":", 2);
            if (parts.length != 2) return null;

            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] ciphertext = Base64.decode(parts[1], Base64.NO_WRAP);

            SecretKey key = getOrCreateAesKey();
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            GCMParameterSpec spec = new GCMParameterSpec(GCM_TAG_BITS, iv);
            cipher.init(Cipher.DECRYPT_MODE, key, spec);

            byte[] plain = cipher.doFinal(ciphertext);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "Failed to decrypt slot secret", e);
            return null;
        }
    }

    private SecretKey getOrCreateAesKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);

        KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }

        KeyGenerator keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();

        keyGenerator.init(spec);
        return keyGenerator.generateKey();
    }

    @Nullable
    public AuthSlotCredential getByMacAndEmail(@NonNull String macAddress, @Nullable String userEmail) {
        String normalizedMac = normalizeMac(macAddress);
        String normalizedEmail = normalizeEmail(userEmail);
        String raw = prefs.getString(keyForMacAndEmail(normalizedMac, normalizedEmail), null);
        return parseCredential(raw);
    }

    private String normalizeMac(@NonNull String macAddress) {
        return macAddress.trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeEmail(@Nullable String email) {
        return email != null ? email.trim().toLowerCase(Locale.ROOT) : "";
    }

    private String keyForMacAndEmail(@NonNull String normalizedMac, @NonNull String normalizedEmail) {
        return PREFIX_CRED + normalizedMac + "_" + normalizedEmail;
    }

    private String keyForActiveUser(@NonNull String normalizedMac) {
        return PREFIX_ACTIVE_USER + normalizedMac;
    }
}