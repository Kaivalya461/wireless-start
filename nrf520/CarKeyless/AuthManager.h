#pragma once

#include <Arduino.h>
#include <stdint.h>
#include <stddef.h>

static const uint8_t MAX_AUTH_SLOTS = 3;
static const uint8_t HMAC_KEY_LEN   = 32; // 256-bit key
static const uint8_t NONCE_LEN      = 16; // 128-bit challenge nonce
static const uint8_t HMAC_TAG_LEN   = 32; // Full HMAC-SHA256 tag

enum AuthRole : uint8_t {
    AUTH_ROLE_NONE    = 0,
    AUTH_ROLE_OWNER   = 1,
    AUTH_ROLE_TRUSTED = 2,
    AUTH_ROLE_REVOKED = 3,
    AUTH_ROLE_INVITED = 4
};

struct AuthSlot {
    bool     active;
    uint8_t  slotId;
    uint8_t  role;
    uint8_t  secret[HMAC_KEY_LEN];
};

// Session lifecycle & state queries
void    authResetSession();
bool    authIsAuthenticated();
bool    authIsOwner();
uint8_t authGetRole();
uint8_t authGetSlotId();

// Slot inspection & provisioning/revocation
uint8_t authCountActiveSlots();
bool    authGenerateChallenge(uint8_t outNonce[NONCE_LEN]);
bool    authVerifyResponse(uint8_t slotId, const uint8_t providedMac[HMAC_TAG_LEN]);
bool    authClaimOwner(AuthSlot* outSlot);
bool    authRollbackPendingClaim();
bool    authAddTrustedUser(AuthSlot* outSlot);
bool    authRevokeSlot(uint8_t slotId);
bool    authResetAllSlots();