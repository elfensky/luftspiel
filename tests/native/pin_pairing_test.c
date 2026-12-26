/* PIN pairing: only a sender that proves the PIN is paired, in any order of the steps.
   run_tests.py turns the client half of UxPlay's srp.c on for this test. */
#include <assert.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "pairing.h"
#include "srp.h"
#include "crypto.h"

struct SRPUser *srp_user_new(SRP_HashAlgorithm, SRP_NGType, const char *, const unsigned char *, int, const char *, const char *, int);
void srp_user_start_authentication(struct SRPUser *, const char **, const unsigned char **, int *);
void srp_user_process_challenge(struct SRPUser *, const unsigned char *, int, const unsigned char *, int, const unsigned char **, int *);
const unsigned char *srp_user_get_session_key(struct SRPUser *, int *);

static const char *DEVICE = "AA:BB:CC:DD:EE:FF";
static const unsigned char CLIENT_PK[ED25519_KEY_SIZE] = { 7, 7, 7 };

/* what a sender sends in step 3: its public key, encrypted with the session key */
static void step3(const unsigned char *session_key, unsigned char *epk, unsigned char *tag) {
    unsigned char key[64], iv[64];
    const char *salts[] = { "Pair-Setup-AES-Key", "Pair-Setup-AES-IV" };
    unsigned char *out[] = { key, iv };
    for (int i = 0; i < 2; i++) {
        sha_ctx_t *ctx = sha_init();
        sha_update(ctx, (const unsigned char *) salts[i], strlen(salts[i]));
        sha_update(ctx, session_key, SRP_SESSION_KEY_SIZE);
        sha_final(ctx, out[i], NULL);
        sha_destroy(ctx);
    }
    iv[15]++;
    assert(gcm_encrypt(CLIENT_PK, ED25519_KEY_SIZE, epk, key, iv, tag) == ED25519_KEY_SIZE);
}

static bool registered(pairing_session_t *session) {
    char *user, *pk = NULL;
    get_pairing_session_client_data(session, &user, &pk);
    bool yes = pk != NULL;
    free(pk);
    return yes;
}

static int pair(pairing_t *pairing, const char *pin, bool prove) {
    pairing_session_t *session = pairing_session_init(pairing);
    const char *salt, *name;
    char *B;
    const unsigned char *A, *M;
    int len_salt, len_B, len_A, len_M, len_K;
    unsigned char proof[SRP_PROOF_SIZE] = { 0 }, epk[ED25519_KEY_SIZE], tag[GCM_AUTHTAG_SIZE], zeros[SRP_SESSION_KEY_SIZE] = { 0 };
    assert(srp_new_user(session, pairing, DEVICE, "1234", &salt, &len_salt, &B, &len_B) == 0);
    const unsigned char *key = zeros;
    if (prove) {
        struct SRPUser *user = srp_user_new(SRP_SHA, SRP_NG, DEVICE, (const unsigned char *) pin, strlen(pin), NULL, NULL, 1);
        srp_user_start_authentication(user, &name, &A, &len_A);
        srp_user_process_challenge(user, (const unsigned char *) salt, len_salt, (const unsigned char *) B, len_B, &M, &len_M);
        memcpy(proof, M, len_M);
        if (srp_validate_proof(session, pairing, A, len_A, proof, sizeof(proof)) < 0) return -2;
        key = srp_user_get_session_key(user, &len_K);
    }
    step3(key, epk, tag);
    int ret = srp_confirm_pair_setup(session, pairing, epk, tag);
    assert(registered(session) == (ret > 0));
    return ret;
}

int main(int argc, char **argv) {
    assert(argc == 2);
    int result;
    pairing_t *pairing = pairing_init_generate(DEVICE, argv[1], &result);
    assert(pairing);

    assert(pair(pairing, "1234", true) > 0);
    assert(pair(pairing, "4321", true) == -2);
    puts("PASS the right PIN pairs, a wrong PIN does not");

    if (pair(pairing, NULL, false) >= 0) {
        puts("FAIL a sender paired without the proof of the PIN");
        return 1;
    }
    puts("PASS a sender that skips the proof is refused");

    unsigned char bytes[64] = { 0 };
    pairing_session_t *session = pairing_session_init(pairing);
    assert(srp_confirm_pair_setup(session, pairing, bytes, bytes) < 0);
    assert(srp_validate_proof(session, pairing, bytes, 32, bytes, SRP_PROOF_SIZE) < 0);
    const char *salt;
    char *B;
    int len_salt, len_B;
    assert(srp_new_user(session, pairing, DEVICE, "1234", &salt, &len_salt, &B, &len_B) == 0);
    assert(srp_validate_proof(session, pairing, bytes, 32, bytes, SRP_PROOF_SIZE) < 0);
    puts("PASS steps out of order and a zero key do not stop the server");
    return 0;
}
