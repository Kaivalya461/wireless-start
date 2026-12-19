#include "AuthManager.h"
#include "ConfigManager.h"
#include <esp_system.h>
#include <mbedtls/md.h>
#include <string.h>

// Per-connection authentication & challenge state
static bool    s_authenticated = false;
static uint8_t s_role          = AUTH_ROLE_NONE;
static uint8_t s_slotId        = 0;
static uint8_t s_nonce[NONCE_LEN];
static bool    s_nonceActive   = false;

static bool fillSecureRandomBytes(uint8_t* buf, size_t len) {
    if (buf == nullptr || len == 0) return false;
    esp_fill_random(buf, len);
    return true;
}

static void computeHmacSha256(const uint8_t* key, size_t keyLen,
                              const uint8_t* msg, size_t msgLen,
                              uint8_t outMac[HMAC_TAG_LEN]) {
    const mbedtls_md_info_t* mdInfo = mbedtls_md_info_from_type(MBEDTLS_MD_SHA256);
    if (mdInfo == nullptr) {
        memset(outMac, 0, HMAC_TAG_LEN);
        return;
    }

    mbedtls_md_context_t ctx;
    mbedtls_md_init(&ctx);
    if (mbedtls_md_setup(&ctx, mdInfo, 1) == 0) {
        mbedtls_md_hmac_starts(&ctx, key, keyLen);
        mbedtls_md_hmac_update(&ctx, msg, msgLen);
        mbedtls_md_hmac_finish(&ctx, outMac);
    } else {
        memset(outMac, 0, HMAC_TAG_LEN);
    }
    mbedtls_md_free(&ctx);
}

static bool constantTimeEquals(const uint8_t* a, const uint8_t* b, size_t len) {
    uint8_t diff = 0;
    for (size_t i = 0; i < len; i++) {
        diff |= (a[i] ^ b[i]);
    }
    return diff == 0;
}

static AuthSlot* findActiveSlot(uint8_t slotId) {
    if (slotId == 0) return nullptr;
    for (uint8_t i = 0; i < MAX_AUTH_SLOTS; i++) {
        if (currentConfig.authSlots[i].active && currentConfig.authSlots[i].slotId == slotId) {
            return &currentConfig.authSlots[i];
        }
    }
    return nullptr;
}

static AuthSlot* allocateFreeSlot(uint8_t role) {
    for (uint8_t i = 0; i < MAX_AUTH_SLOTS; i++) {
        if (!currentConfig.authSlots[i].active) {
            uint8_t secret[HMAC_KEY_LEN];
            if (!fillSecureRandomBytes(secret, HMAC_KEY_LEN)) {
                return nullptr;
            }

            currentConfig.authSlots[i].active = true;
            currentConfig.authSlots[i].slotId = i + 1; // 1..MAX_AUTH_SLOTS
            currentConfig.authSlots[i].role   = role;
            memcpy(currentConfig.authSlots[i].secret, secret, HMAC_KEY_LEN);
            memset(secret, 0, HMAC_KEY_LEN);
            return &currentConfig.authSlots[i];
        }
    }
    return nullptr;
}

static bool deactivateSlot(uint8_t slotId) {
    AuthSlot* slot = findActiveSlot(slotId);
    if (slot == nullptr) return false;

    slot->active = false;
    slot->role   = AUTH_ROLE_REVOKED;
    memset(slot->secret, 0, HMAC_KEY_LEN);
    return true;
}

void authResetSession() {
    s_authenticated = false;
    s_role          = AUTH_ROLE_NONE;
    s_slotId        = 0;
    s_nonceActive   = false;
    memset(s_nonce, 0, NONCE_LEN);
}

bool authIsAuthenticated() {
    return s_authenticated;
}

bool authIsOwner() {
    return s_authenticated && (s_role == AUTH_ROLE_OWNER);
}

uint8_t authGetRole() {
    return s_authenticated ? s_role : AUTH_ROLE_NONE;
}

uint8_t authGetSlotId() {
    return s_authenticated ? s_slotId : 0;
}

uint8_t authCountActiveSlots() {
    uint8_t count = 0;
    for (uint8_t i = 0; i < MAX_AUTH_SLOTS; i++) {
        if (currentConfig.authSlots[i].active) {
            count++;
        }
    }
    return count;
}

bool authGenerateChallenge(uint8_t outNonce[NONCE_LEN]) {
    if (outNonce == nullptr) return false;

    s_nonceActive = false;
    memset(s_nonce, 0, NONCE_LEN);

    if (!fillSecureRandomBytes(s_nonce, NONCE_LEN)) {
        return false;
    }

    s_nonceActive = true;
    memcpy(outNonce, s_nonce, NONCE_LEN);
    return true;
}

bool authVerifyResponse(uint8_t slotId, const uint8_t providedMac[HMAC_TAG_LEN]) {
    if (!s_nonceActive || providedMac == nullptr) {
        authResetSession();
        return false;
    }

    AuthSlot* slot = findActiveSlot(slotId);
    if (slot == nullptr) {
        authResetSession();
        return false;
    }

    if (slot->role != AUTH_ROLE_OWNER &&
        slot->role != AUTH_ROLE_TRUSTED &&
        slot->role != AUTH_ROLE_INVITED) {
        authResetSession();
        return false;
    }

    uint8_t expectedMac[HMAC_TAG_LEN];
    computeHmacSha256(slot->secret, HMAC_KEY_LEN, s_nonce, NONCE_LEN, expectedMac);

    bool valid = constantTimeEquals(providedMac, expectedMac, HMAC_TAG_LEN);
    memset(expectedMac, 0, HMAC_TAG_LEN);

    // Nonce is always single-use once verified or failed
    s_nonceActive = false;
    memset(s_nonce, 0, NONCE_LEN);

    if (!valid) {
        authResetSession();
        return false;
    }

    bool promotedToTrusted = false;
    if (slot->role == AUTH_ROLE_INVITED) {
        slot->role = AUTH_ROLE_TRUSTED;
        promotedToTrusted = true;
    }

    s_authenticated = true;
    s_role          = slot->role;
    s_slotId        = slot->slotId;

    if (promotedToTrusted) {
        saveConfig();
    }

    return true;
}

bool authClaimOwner(AuthSlot* outSlot) {
    uint8_t activeCount = authCountActiveSlots();
    if (activeCount != 0) {
        if (Serial) {
            Serial.print(">>> authClaimOwner blocked: active slots != 0 (count=");
            Serial.print(activeCount);
            Serial.println(")");
        }
        return false;
    }

    AuthSlot* ownerSlot = allocateFreeSlot(AUTH_ROLE_OWNER);
    if (ownerSlot == nullptr) {
        if (Serial) {
            Serial.println(">>> authClaimOwner failed: allocateFreeSlot returned nullptr (RNG/slot issue)");
        }
        return false;
    }

    saveConfig();

    s_authenticated = true;
    s_role          = AUTH_ROLE_OWNER;
    s_slotId        = ownerSlot->slotId;
    s_nonceActive   = false;
    memset(s_nonce, 0, NONCE_LEN);

    if (outSlot != nullptr) {
        *outSlot = *ownerSlot;
    }

    if (Serial) {
        Serial.print(">>> authClaimOwner succeeded: slotId=");
        Serial.print(ownerSlot->slotId);
        Serial.print(" role=");
        Serial.println(ownerSlot->role);
    }
    return true;
}

bool authRollbackPendingClaim() {
    bool changed = false;
    for (int i = 0; i < MAX_AUTH_SLOTS; i++) {
        if (currentConfig.authSlots[i].active) {
            currentConfig.authSlots[i].active = false;
            currentConfig.authSlots[i].slotId = 0;
            currentConfig.authSlots[i].role   = AUTH_ROLE_NONE;
            memset(currentConfig.authSlots[i].secret, 0, HMAC_KEY_LEN);
            changed = true;
        }
    }
    authResetSession();
    if (changed) {
        saveConfig();
    }
    return changed;
}

bool authAddTrustedUser(AuthSlot* outSlot) {
    if (!authIsOwner()) {
        return false;
    }

    AuthSlot* invitedSlot = allocateFreeSlot(AUTH_ROLE_INVITED);
    if (invitedSlot == nullptr) {
        return false;
    }

    saveConfig();

    if (outSlot != nullptr) {
        *outSlot = *invitedSlot;
    }
    return true;
}

bool authRevokeSlot(uint8_t slotId) {
    if (!authIsOwner()) {
        return false;
    }

    if (!deactivateSlot(slotId)) {
        return false;
    }

    saveConfig();
    return true;
}

bool authResetAllSlots() {
    authResetSession();
    for (int i = 0; i < MAX_AUTH_SLOTS; i++) {
        currentConfig.authSlots[i].active = false;
        currentConfig.authSlots[i].slotId = 0;
        currentConfig.authSlots[i].role = AUTH_ROLE_NONE;
        memset(currentConfig.authSlots[i].secret, 0, HMAC_KEY_LEN);
    }
    saveConfig();
    return true;
}