#ifndef GENERATOR_H
#define GENERATOR_H
#include <stdint.h>

typedef struct TokenGenerator TokenGenerator;

typedef struct {
    int32_t major;
    int32_t minor;
    int32_t patch;
} PlayCoreVersion;

// https://developer.android.com/google/play/integrity/reference/com/google/android/play/core/release-notes
PlayCoreVersion DEFAULT_PLAYCORE_VER = {
    .major = 1,
    .minor = 7,
    .patch = 0,
};

typedef struct {
    const char *package_name;
    bool has_cloud_project_id;
    const char *cloud_project_id;
    PlayCoreVersion playcore_version;
    const char *nonce_b64;
} ClassicTokenRequest;

typedef struct {
    const char *package_name;
    const char *cloud_project_id;
    PlayCoreVersion playcore_version;
    int32_t webview_request_mode;
} StandardWarmupRequest;

typedef struct {
    const char *package_name;
    const char *cloud_project_id;
    PlayCoreVersion playcore_version;
    int32_t webview_request_mode;
    const char *request_hash;
    const int32_t *verdict_opt_out;
} StandardTokenRequest;

TokenGenerator *generator_init();
void generator_deinit(TokenGenerator *generator);

typedef enum {
    GENERATOR_OK,
    GENERATOR_INTERNAL_ERROR,
    GENERATOR_PACKAGE_NOT_INSTALLED,
    GENERATOR_INVALID_CLOUD_PROJECT_ID,
    GENERATOR_TOO_MANY_REQUESTS,
} GeneratorStatus;

typedef struct {
    GeneratorStatus status;
    char *token;
} GenerateResult;

GenerateResult generator_classic_token(TokenGenerator *generator, ClassicTokenRequest req);
GeneratorStatus generator_standard_warmup(TokenGenerator *generator, StandardWarmupRequest req);
GenerateResult generator_standard_token(TokenGenerator *generator, StandardTokenRequest req);

#endif // GENERATOR_H
