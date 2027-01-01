#include <arpa/inet.h>
#include <asm-generic/fcntl.h>
#include <assert.h>
#include <fcntl.h>
#include <unistd.h>
#include <asm-generic/errno-base.h>
#include <inttypes.h>
#include <poll.h>
#include <errno.h>
#include <netinet/in.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/system_properties.h>
#include <unistd.h>
#include "generator.h"
#include "log.h"
#include "http.h"
#include "../deps/frida-core.h"

#define MAX_CONTENT_LENGTH 4096

#define DEFAULT_AUTH_KEY_LEN 32

char auth_key[512] = { 0 };
size_t auth_key_len = 0;

char device_model[PROP_VALUE_MAX];

TokenGenerator *generator = NULL;

static pthread_mutex_t log_mutex = PTHREAD_MUTEX_INITIALIZER;

typedef enum {
    AUTH_NO_HEADER,
    AUTH_INVALID,
    AUTH_VALID,
} AuthorizationKind;

static bool respond_json(int client_fd, HttpStatus status, JsonBuilder *builder);
static JsonNode *read_json(HttpReader *reader, size_t content_length);
static bool
respond_error(int client_fd, HttpStatus status, const char *code_z, const char *message_z);
static bool respond_bad_request(int client_fd, const char *message_z);

__attribute__((noinline)) static int ct_memcmp(const char *a, const char *b, size_t n) {
    volatile char diff = 0;
    for (size_t i = 0; i < n; i++) {
        diff |= a[i] ^ b[i];
    }
    return diff == 0;
}

static inline void log_lock_impl(bool lock, void *udata) {
    (void)udata;
    if (lock) {
        pthread_mutex_lock(&log_mutex);
    } else {
        pthread_mutex_unlock(&log_mutex);
    }
}

bool is_numeric(const char *str) {
    if (!str || *str == '\0')
        return false;
    for (size_t i = 0; str[i]; i++) {
        if (str[i] < '0' || str[i] > '9') {
            return false;
        }
    }
    return true;
}

bool read_int_member(int client_fd, JsonObject *obj, const char *member_z, int32_t *out_int) {
    JsonNode *node = json_object_get_member(obj, member_z);
    if (!node) {
        char msg[128];
        snprintf(msg, sizeof(msg), "%s must be present in playCoreVersion", member_z);
        respond_bad_request(client_fd, msg);
        return false;
    }

    if (json_node_get_value_type(node) != G_TYPE_INT64 || json_node_get_int(node) < INT32_MIN ||
        json_node_get_int(node) > INT32_MAX) {
        char msg[128];
        snprintf(msg, sizeof(msg), "%s must be an int in playCoreVersion", member_z);
        respond_bad_request(client_fd, msg);
        return false;
    }
    *out_int = (int32_t)json_node_get_int(node);
    return true;
}

bool read_playcore_version(int client_fd, JsonObject *obj, PlayCoreVersion *out_ver) {
    JsonNode *ver_node = json_object_get_member(obj, "playCoreVersion");
    if (!ver_node) {
        return true;
    }

    if (!JSON_NODE_HOLDS_OBJECT(ver_node)) {
        respond_bad_request(client_fd, "playCoreVersion must be omitted or an object");
        return false;
    }
    JsonObject *ver_obj = json_node_get_object(ver_node);

    int32_t major, minor, patch;
    if (read_int_member(client_fd, ver_obj, "major", &major) &&
        read_int_member(client_fd, ver_obj, "minor", &minor) &&
        read_int_member(client_fd, ver_obj, "patch", &patch)) {
        out_ver->major = major;
        out_ver->minor = minor;
        out_ver->patch = patch;
        return true;
    }
    return false;
}

static bool respond_json(int client_fd, HttpStatus status, JsonBuilder *builder) {
    JsonNode *root = json_builder_get_root(builder);

    JsonGenerator *generator = json_generator_new();
    json_generator_set_root(generator, root);

    gsize len;
    gchar *json = json_generator_to_data(generator, &len);

    const char content_type[] = "application/json";
    HttpResponse resp = {
        .status = status,
        .content_type = content_type,
        .content_type_len = sizeof(content_type) - 1,
        .body = json,
        .body_len = len,
    };

    bool result = http_respond(client_fd, resp);

    g_free(json);
    g_object_unref(generator);
    json_node_unref(root);
    g_object_unref(builder);
    return result;
}

static JsonNode *read_json(HttpReader *reader, size_t content_length) {
    if (content_length == 0) {
        (void)respond_bad_request(reader->client_fd, "Valid content length must be provided");
        return NULL;
    }

    assert(MAX_CONTENT_LENGTH >= content_length);
    char buf[MAX_CONTENT_LENGTH + 1] = { 0 };
    if (!http_read_body(reader, buf, content_length)) {
        return NULL;
    }

    JsonParser *parser;
    GError *error = NULL;

    parser = json_parser_new();
    if (!json_parser_load_from_data(parser, buf, (gssize)content_length, &error)) {
        log_debug("Failed to parse json from client: %s; json = '%s'", error->message, buf);
        g_error_free(error);
        g_object_unref(parser);
        (void)respond_bad_request(reader->client_fd, "Invalid json body");
        return NULL;
    }

    JsonNode *root = json_parser_get_root(parser);
    if (!JSON_NODE_HOLDS_OBJECT(root)) {
        g_object_unref(parser);
        (void)respond_bad_request(reader->client_fd, "Root json must be an object");
        return NULL;
    }

    root = json_node_copy(root);
    g_object_unref(parser);
    return root;
}

static bool
respond_error(int client_fd, HttpStatus status, const char *code_z, const char *message_z) {
    log_debug("Responding to client with error code %s: '%s'", code_z, message_z);
    JsonBuilder *builder = json_builder_new();
    json_builder_begin_object(builder);

    json_builder_set_member_name(builder, "type");
    json_builder_add_string_value(builder, "error");

    json_builder_set_member_name(builder, "errorCode");
    json_builder_add_string_value(builder, code_z);

    json_builder_set_member_name(builder, "errorMessage");
    json_builder_add_string_value(builder, message_z);

    json_builder_end_object(builder);
    return respond_json(client_fd, status, builder);
}

static bool respond_bad_request(int client_fd, const char *message_z) {
    return respond_error(client_fd, HTTP_BAD_REQUEST, "bad_request", message_z);
}

static bool ensure_method(int client_fd, HttpHead head, const char *method_z) {
    if (strcmp(head.method, method_z) == 0) {
        return true;
    }

    char msg[128];
    snprintf(msg, sizeof(msg), "Method must be %s", method_z);

    (void)respond_error(client_fd, HTTP_METHOD_NOT_ALLOWED, "bad_request", msg);
    return false;
}

static bool ensure_authorized(int client_fd, AuthorizationKind authorization) {
    switch (authorization) {
    default:
        abort();
    case AUTH_NO_HEADER:
        respond_error(client_fd,
                      HTTP_UNAUTHORIZED,
                      "unauthorized",
                      "Authorization header must be provided with auth key, e.g. "
                      "Authorization: Bearer ${authKey}");
        return false;
    case AUTH_INVALID:
        respond_error(client_fd, HTTP_UNAUTHORIZED, "unauthorized", "Provided auth key is invalid");
        return false;
    case AUTH_VALID:
        return true;
    }
}

static bool handleGeneratorStatus(int client_fd, GeneratorStatus status) {
    switch (status) {
    default:
        abort();
    case GENERATOR_OK:
        return true;
    case GENERATOR_INTERNAL_ERROR:
        respond_error(client_fd,
                      HTTP_INTERNAL_SERVER_ERROR,
                      "internal_error",
                      "Internal error occurred, see server logs");
        return false;
    case GENERATOR_PACKAGE_NOT_INSTALLED:
        respond_error(client_fd,
                      HTTP_SERVICE_UNAVAILABLE,
                      "app_not_installed",
                      "Provided app package is not installed on the server. Please install the "
                      "original, unmodified app from the Play Store");
        return false;
    case GENERATOR_INVALID_CLOUD_PROJECT_ID:
        respond_error(client_fd,
                      HTTP_BAD_REQUEST,
                      "invalid_cloud_project_id",
                      "Provided cloud project id is invalid");
        return false;
    case GENERATOR_TOO_MANY_REQUESTS:
        respond_error(client_fd,
                      HTTP_TOO_MANY_REQUESTS,
                      "too_many_requests",
                      "Too many integrity requests for app package, or app has exceeded its daily "
                      "request quota");
        return false;
    }
}

static void *handle_client(void *arg) {
    int client_fd = (int)(intptr_t)arg;
    JsonNode *root = NULL;
    GenerateResult result = { 0 };
    log_trace("Handling client");

    HttpReader reader = { .client_fd = client_fd };

    HttpHead head = http_read_head(&reader);
    switch (head.result) {
    default:
        abort();
    case HEAD_OK:
        break;
    case HEAD_BAD_PATH:
        respond_bad_request(client_fd, "Invalid http path");
        goto cleanup;
    case HEAD_BAD_VERSION:
        respond_bad_request(client_fd, "Unsupported HTTP version, must be 1.1");
        goto cleanup;
    case HEAD_EOF:
        goto cleanup;
    }

    size_t content_length = 0;
    AuthorizationKind authorization = AUTH_NO_HEADER;

    for (size_t i = 0;; i++) {
        char header_buf[4096] = { 0 };
        HttpHeader header = http_read_header(&reader, header_buf, sizeof(header_buf));
        if (header.is_error) {
            goto cleanup;
        }
        if (!header.name) {
            break;
        }
        if (!header.value) {
            continue; // empty header
        }

        if (strcmp(header.name, "content-length") == 0) {
            char *end;
            uintmax_t value = strtoumax(header.value, &end, 10);

            if (end == header.value || *end != '\0' || errno == ERANGE) {
                (void)respond_bad_request(client_fd, "Bad content length");
                goto cleanup;
            }
            if (value > MAX_CONTENT_LENGTH) {
                respond_error(
                    client_fd, HTTP_CONTENT_TOO_LARGE, "bad_request", "Content length too big");
                goto cleanup;
            }
            content_length = (size_t)value;
        } else if (strcmp(header.name, "authorization") == 0) {
            const char bearer[] = "Bearer ";
            size_t bearer_len = sizeof(bearer) - 1;

            const char *check_key = header.value;
            size_t check_key_len = strlen(check_key);
            if (strlen(header.value) >= bearer_len) {
                char prev = header.value[bearer_len];
                header.value[bearer_len] = '\0';
                // Bearer authkey\0
                // -> Bearer \0uthkey\0
                if (strcmp(check_key, bearer) == 0) {
                    // starts with "Bearer ", cut it off
                    check_key = header.value + bearer_len;
                    check_key_len -= bearer_len;
                }
                // reset
                header.value[bearer_len] = prev;
            }

            if (check_key_len < sizeof(auth_key)) {
                // log_debug("Check authorization key: '%s' == '%s'", check_key, auth_key);
                char check_key_padded[sizeof(auth_key)] = { 0 };
                memcpy(check_key_padded, check_key, check_key_len);

                bool is_valid = ct_memcmp(auth_key, check_key_padded, sizeof(auth_key)) &&
                                check_key_len == auth_key_len;
                authorization = is_valid ? AUTH_VALID : AUTH_INVALID;
            } else {
                authorization = AUTH_INVALID;
            }
        }

        if (i > 100) {
            (void)respond_bad_request(client_fd, "Too many headers");
            goto cleanup;
        }
    }

    if (strcmp(head.path, "/duplicity/ping") == 0) {
        if (!ensure_method(client_fd, head, "GET")) {
            goto cleanup;
        }
        if (content_length != 0) {
            (void)respond_bad_request(client_fd, "Body not allowed for GET");
            goto cleanup;
        }
        if (!ensure_authorized(client_fd, authorization)) {
            goto cleanup;
        }

        JsonBuilder *builder = json_builder_new();
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "pong");

        json_builder_set_member_name(builder, "message");

        char msg[128];
        snprintf(msg, sizeof(msg), "Pong from %s!", device_model);
        json_builder_add_string_value(builder, msg);

        json_builder_end_object(builder);
        if (!respond_json(client_fd, HTTP_OK, builder)) {
            goto cleanup;
        }
    } else if (strcmp(head.path, "/duplicity/integrity-classic-token") == 0) {
        if (!ensure_method(client_fd, head, "POST")) {
            goto cleanup;
        }
        if (!ensure_authorized(client_fd, authorization)) {
            goto cleanup;
        }
        root = read_json(&reader, content_length);
        if (!root) {
            goto cleanup;
        }
        JsonObject *obj = json_node_get_object(root);

        const char *package_name =
            json_object_get_string_member_with_default(obj, "packageName", NULL);
        if (!package_name) {
            respond_bad_request(client_fd, "packageName not provided");
            goto cleanup;
        }

        const char *cloud_project_id =
            json_object_get_string_member_with_default(obj, "cloudProjectId", "");
        if (!cloud_project_id || (*cloud_project_id != '\0' && !is_numeric(cloud_project_id))) {
            respond_bad_request(client_fd, "cloudProjectId must be numeric string");
            goto cleanup;
        }

        PlayCoreVersion playcore_ver = DEFAULT_PLAYCORE_VER;
        if (!read_playcore_version(client_fd, obj, &playcore_ver)) {
            goto cleanup;
        }

        const char *nonce_b64 = json_object_get_string_member_with_default(obj, "nonceB64", NULL);
        if (!nonce_b64) {
            respond_bad_request(client_fd, "nonceB64 not provided");
            goto cleanup;
        }

        log_info("Generating classic token");
        ClassicTokenRequest req = {
            .package_name = package_name,
            .has_cloud_project_id = *cloud_project_id != '\0',
            .cloud_project_id = cloud_project_id,
            .playcore_version = playcore_ver,
            .nonce_b64 = nonce_b64,
        };
        result = generator_classic_token(generator, req);
        if (!handleGeneratorStatus(client_fd, result.status)) {
            goto cleanup;
        }

        JsonBuilder *builder = json_builder_new();
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "token");

        json_builder_set_member_name(builder, "token");
        json_builder_add_string_value(builder, result.token);

        json_builder_end_object(builder);
        if (!respond_json(client_fd, HTTP_OK, builder)) {
            goto cleanup;
        }
    } else if (strcmp(head.path, "/duplicity/integrity-standard-warmup") == 0) {
        if (!ensure_method(client_fd, head, "POST")) {
            goto cleanup;
        }
        if (!ensure_authorized(client_fd, authorization)) {
            goto cleanup;
        }
        root = read_json(&reader, content_length);
        if (!root) {
            goto cleanup;
        }
        JsonObject *obj = json_node_get_object(root);

        const char *package_name =
            json_object_get_string_member_with_default(obj, "packageName", NULL);
        if (!package_name) {
            respond_bad_request(client_fd, "packageName not provided");
            goto cleanup;
        }

        const char *cloud_project_id =
            json_object_get_string_member_with_default(obj, "cloudProjectId", "");
        if (!is_numeric(cloud_project_id)) {
            respond_bad_request(client_fd, "cloudProjectId must be numeric string");
            goto cleanup;
        }

        PlayCoreVersion playcore_ver = DEFAULT_PLAYCORE_VER;
        if (!read_playcore_version(client_fd, obj, &playcore_ver)) {
            goto cleanup;
        }

        int64_t webview_request_mode =
            json_object_get_int_member_with_default(obj, "webViewRequestMode", 0);
        if (webview_request_mode < INT32_MIN || webview_request_mode > INT32_MAX) {
            respond_bad_request(client_fd, "webViewRequestMode must be int");
            goto cleanup;
        }

        log_info("Warming up standard token");
        StandardWarmupRequest req = {
            .package_name = package_name,
            .cloud_project_id = cloud_project_id,
            .playcore_version = playcore_ver,
            .webview_request_mode = (int32_t)webview_request_mode,
        };
        GeneratorStatus status = generator_standard_warmup(generator, req);
        if (!handleGeneratorStatus(client_fd, status)) {
            goto cleanup;
        }

        JsonBuilder *builder = json_builder_new();
        json_builder_begin_object(builder);
        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "warmed_up");
        json_builder_end_object(builder);
        if (!respond_json(client_fd, HTTP_OK, builder)) {
            goto cleanup;
        }
    } else if (strcmp(head.path, "/duplicity/integrity-standard-token") == 0) {
        if (!ensure_method(client_fd, head, "POST")) {
            goto cleanup;
        }
        if (!ensure_authorized(client_fd, authorization)) {
            goto cleanup;
        }
        root = read_json(&reader, content_length);
        if (!root) {
            goto cleanup;
        }
        JsonObject *obj = json_node_get_object(root);

        const char *package_name =
            json_object_get_string_member_with_default(obj, "packageName", NULL);
        if (!package_name) {
            respond_bad_request(client_fd, "packageName not provided");
            goto cleanup;
        }

        const char *cloud_project_id =
            json_object_get_string_member_with_default(obj, "cloudProjectId", "");
        if (!is_numeric(cloud_project_id)) {
            respond_bad_request(client_fd, "cloudProjectId must be numeric string");
            goto cleanup;
        }

        PlayCoreVersion playcore_ver = DEFAULT_PLAYCORE_VER;
        if (!read_playcore_version(client_fd, obj, &playcore_ver)) {
            goto cleanup;
        }

        int64_t webview_request_mode =
            json_object_get_int_member_with_default(obj, "webViewRequestMode", 0);
        if (webview_request_mode < INT32_MIN || webview_request_mode > INT32_MAX) {
            respond_bad_request(client_fd, "webViewRequestMode must be int");
            goto cleanup;
        }

        const char *request_hash =
            json_object_get_string_member_with_default(obj, "requestHash", NULL);
        if (!request_hash) {
            respond_bad_request(client_fd, "requestHash not provided");
            goto cleanup;
        }

        bool optout_app_access = false;

        JsonNode *verdict_opt_out_node = json_object_get_member(obj, "verdictOptOut");
        if (verdict_opt_out_node) {
            if (!JSON_NODE_HOLDS_ARRAY(verdict_opt_out_node)) {
                respond_bad_request(client_fd, "verdictOptOut must be an array");
                goto cleanup;
            }

            JsonArray *arr = json_node_get_array(verdict_opt_out_node);
            guint n = json_array_get_length(arr);
            if (n > 1) {
                respond_bad_request(
                    client_fd,
                    "verdictOptOut is invalid, can only contain [1] right now (APP_ACCESS_RISK)");
                goto cleanup;
            }

            if (n == 1) {
                JsonNode *el = json_array_get_element(arr, 0);
                if (json_node_get_value_type(el) != G_TYPE_INT64) {
                    respond_bad_request(client_fd, "verdictOptOut elements must be integers");
                    goto cleanup;
                }
                gint64 v = json_node_get_int(el);
                if (v != 1) {
                    respond_bad_request(client_fd,
                                        "verdictOptOut is invalid, can only contain [1] right now "
                                        "(APP_ACCESS_RISK)");
                    goto cleanup;
                }
                optout_app_access = true;
            }
        }

        int32_t verdict_opt_out[2] = { 0 };
        if (optout_app_access) {
            verdict_opt_out[0] = 1;
        }

        log_info("Generating standard token");
        StandardTokenRequest req = {
            .package_name = package_name,
            .cloud_project_id = cloud_project_id,
            .playcore_version = playcore_ver,
            .webview_request_mode = (int32_t)webview_request_mode,
            .request_hash = request_hash,
            .verdict_opt_out = verdict_opt_out,
        };
        result = generator_standard_token(generator, req);
        if (!handleGeneratorStatus(client_fd, result.status)) {
            goto cleanup;
        }

        JsonBuilder *builder = json_builder_new();
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "token");

        json_builder_set_member_name(builder, "token");
        json_builder_add_string_value(builder, result.token);

        json_builder_end_object(builder);
        if (!respond_json(client_fd, HTTP_OK, builder)) {
            goto cleanup;
        }
    } else {
        respond_error(client_fd, HTTP_NOT_FOUND, "bad_request", "Not Found");
        goto cleanup;
    }

cleanup:
    if (result.token)
        free(result.token);
    if (root)
        json_node_unref(root);
    http_graceful_shutdown(client_fd);
    close(client_fd);
    log_info("Closed client");
    return NULL;
}

void generate_auth_key() {
    unsigned char raw[DEFAULT_AUTH_KEY_LEN / 2];
    arc4random_buf(raw, sizeof(raw));

    static const char hex[] = "0123456789abcdef";
    for (size_t i = 0; i < sizeof(raw); i++) {
        auth_key[i * 2] = hex[raw[i] >> 4];
        auth_key[i * 2 + 1] = hex[raw[i] & 0xF];
    }
}

bool write_to_file(const char *path, int fd, const char *str_z) {
    size_t str_len = strlen(str_z);
    size_t written = 0;
    while (written < str_len) {
        ssize_t result = write(fd, str_z + written, str_len - written);
        if (result < 0) {
            if (errno == EINTR) {
                continue;
            }

            log_error("Failed to write to file %s: %s", path, strerror(errno));
            return false;
        }
        written += (size_t)result;
    }
    return true;
}

bool read_from_file(const char *path, int fd, char *buf, size_t buf_cap) {
    size_t size = 0;
    while (size < buf_cap - 1) {
        ssize_t result = read(fd, buf + size, buf_cap - size - 1);
        if (result < 0) {
            if (errno == EINTR) {
                continue;
            }
            log_fatal("Failed to read %s: %s", path, strerror(errno));
            return false;
        }
        if (result == 0) {
            if (size == 0) {
                log_fatal("File %s is empty? delete or fix it", path);
                return false;
            }
            return true;
        }
        size += (size_t)result;
    }
    log_fatal("File %s is too long, max %lu chars", path, buf_cap - 1);
    return false;
}

#define LOAD_OK -1
#define LOAD_ERR -2

int load_config_file(const char *path, char *buf, size_t buf_cap) {
    for (;;) {
        int fd = open(path, O_RDWR | O_CREAT | O_EXCL, 0600);
        if (fd < 0) {
            if (errno == EINTR) {
                continue;
            }

            if (errno == EEXIST) {
                // file already exists, read it
                fd = open(path, O_RDONLY);
                if (fd < 0) {
                    log_fatal("Failed to open %s: %s", path, strerror(errno));
                    return LOAD_ERR;
                }
                bool result = read_from_file(path, fd, buf, buf_cap);
                close(fd);
                return result ? LOAD_OK : LOAD_ERR;
            }

            log_fatal("Failed to open %s: %s", path, strerror(errno));
            return LOAD_ERR;
        }

        // file didn't exist before and was created
        // caller has to write to it
        return fd;
    }
}

bool load_auth_key() {
    const char *path = "auth-key.txt";
    int fd = load_config_file(path, auth_key, sizeof(auth_key));
    if (fd == LOAD_ERR) {
        return false;
    }
    if (fd == LOAD_OK) {
        return true;
    }

    generate_auth_key();
    bool result = write_to_file(path, fd, auth_key);
    close(fd);
    return result;
}

int32_t load_port() {
    const char *path = "port.txt";

    char buf[16] = { 0 };

    int fd = load_config_file(path, buf, sizeof(buf));
    if (fd == LOAD_ERR) {
        return -1;
    }
    if (fd == LOAD_OK) {
        char *end;
        long port = strtol(buf, &end, 10);
        if (buf == end || *end != '\0' || errno == ERANGE || port < 0 || port > UINT16_MAX) {
            log_fatal("Invalid port in port.txt: %s", buf);
            return -1;
        }
        return (int32_t)port;
    }

    int32_t min = 10000;
    int32_t max = 50000;
    int32_t port = min + rand() % (max - min + 1);
    snprintf(buf, sizeof(buf), "%d", port);

    bool result = write_to_file(path, fd, buf);
    close(fd);
    if (!result) {
        return -1;
    }
    return port;
}

int main(void) {
    int server_fd = -1;
    FILE *log_file = NULL;

    const char *log_level = getenv("DUPLICITY_LOG");
    if (log_level) {
        if (strcmp(log_level, "trace") == 0) {
            log_set_level(LOG_TRACE);
        } else if (strcmp(log_level, "debug") == 0) {
            log_set_level(LOG_DEBUG);
        } else if (strcmp(log_level, "info") == 0) {
            log_set_level(LOG_INFO);
        } else if (strcmp(log_level, "warn") == 0) {
            log_set_level(LOG_WARN);
        } else if (strcmp(log_level, "error") == 0) {
            log_set_level(LOG_ERROR);
        } else if (strcmp(log_level, "fatal") == 0) {
            log_set_level(LOG_FATAL);
        } else {
            log_error("Unknown log level %s", log_level);
        }
    }

    log_file = fopen("duplicity.log", "a");
    if (!log_file) {
        log_error("Failed to open duplicity.log for logging output");
    } else {
        (void)log_add_fp(log_file, LOG_TRACE);
    }

    log_set_lock(log_lock_impl, NULL);

    setvbuf(stdout, NULL, _IOLBF, 0);
    srand((unsigned)time(NULL));

    if (!load_auth_key()) {
        return 1;
    }
    auth_key_len = strlen(auth_key);
    log_info("Auth key: '%s'", auth_key);

    int32_t port = load_port();
    if (port < 0) {
        return 1;
    }

    __system_property_get("ro.product.model", device_model);
    log_info("Device model: '%s'", device_model);

    frida_init();
    generator = generator_init();
    if (!generator) {
        log_fatal("Failed to create generator");
        return 1;
    }

    server_fd = socket(AF_INET, SOCK_STREAM, 0);
    if (server_fd < 0) {
        log_fatal("Failed to create socket: %s", strerror(errno));
        goto cleanup;
    }

    int opt = 1;
    if (setsockopt(server_fd, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt)) < 0) {
        log_fatal("Failed to setsockopt(SO_REUSEADDR): %s", strerror(errno));
        goto cleanup;
    }

    struct sockaddr_in address = {
        .sin_family = AF_INET,
        .sin_port = htons((uint16_t)port),
        .sin_addr.s_addr = htonl(INADDR_ANY),
    };

    if (bind(server_fd, (struct sockaddr *)&address, sizeof(address)) < 0) {
        log_fatal("Failed to bind socket: %s", strerror(errno));
        goto cleanup;
    }

    if (listen(server_fd, 10) < 0) {
        log_fatal("Failed to listen on socket: %s", strerror(errno));
        goto cleanup;
    }

    log_info("listening on port %d...", port);
    for (;;) {
        int client_fd = accept(server_fd, NULL, NULL);
        if (client_fd < 0) {
            if (errno == EINTR) {
                continue;
            }

            log_fatal("Failed to accept on socket: %s", strerror(errno));
            continue;
        }

        log_info("Client connected");

        pthread_t thread;
        if (pthread_create(&thread, NULL, handle_client, (void *)(intptr_t)client_fd) != 0) {
            close(client_fd);
            log_fatal("Failed to create client thread: %s", strerror(errno));
            continue;
        }
        pthread_detach(thread);
    }

cleanup:
    if (log_file)
        fclose(log_file);
    if (server_fd != -1)
        close(server_fd);
    return 1;
}
