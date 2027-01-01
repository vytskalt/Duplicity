#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/endian.h>
#include <unistd.h>
#include "generator.h"
#include "log.h"
#include "../deps/frida-core.h"

typedef enum {
    TASK_CLASSIC_TOKEN,
    TASK_STANDARD_WARMUP,
    TASK_STANDARD_TOKEN,
} TaskTag;

typedef struct {
    TaskTag tag;
    union {
        ClassicTokenRequest classic_token;
        StandardWarmupRequest standard_warmup;
        StandardTokenRequest standard_token;
    } as;
} Task;

typedef enum {
    TASK_OK,
    TASK_INTERNAL_ERROR,
    TASK_PACKAGE_NOT_INSTALLED,
    TASK_INVALID_CLOUD_PROJECT_ID,
    TASK_TOO_MANY_REQUESTS,
    TASK_STANDARD_INVALID_TOKEN_PROVIDER,
} TaskResultType;

typedef struct {
    GMainLoop *loop;
    bool is_done;
    bool timed_out;
    TaskResultType result_type;
    char *result_token;
} PendingTask;

typedef enum {
    ATTACHMENT_IDLE_OR_INTERNAL_ERROR,
    ATTACHMENT_PACKAGE_NOT_INSTALLED,
    ATTACHMENT_ATTACHED,
} AttachmentStatus;

typedef struct {
    AttachmentStatus status;
    char package_name[223 + 1]; // kMaxPackageNameSize + null
    bool is_warmed_up;
    PendingTask task;

    FridaSession *session;
    FridaScript *script;
} Attachment;

struct TokenGenerator {
    GMutex mtx;
    GMainContext *ctx;
    FridaDeviceManager *manager;
    FridaDevice *local_device;
    Attachment current_attachment;
};

static void
on_message(FridaScript *script, const gchar *message_json, GBytes *data, gpointer user_data);

static void generator_attach(TokenGenerator *generator, const char package_name[]);
static void generator_deattach(TokenGenerator *generator, AttachmentStatus set_status);

static void send_json_request(FridaScript *script, JsonBuilder *builder);

TokenGenerator *generator_init() {
    TokenGenerator *generator = calloc(1, sizeof(TokenGenerator));
    if (!generator)
        return NULL;

    generator->ctx = g_main_context_new();
    g_main_context_push_thread_default(generator->ctx);

    generator->manager = frida_device_manager_new();

    GError *error = NULL;
    FridaDeviceList *devices =
        frida_device_manager_enumerate_devices_sync(generator->manager, NULL, &error);
    if (error) {
        log_fatal("Enumerate devices error: %s", error->message);
        g_error_free(error);
        goto fail;
    }

    int num_devices = frida_device_list_size(devices);

    for (int i = 0; i < num_devices; i++) {
        FridaDevice *device = frida_device_list_get(devices, i);

        if (frida_device_get_dtype(device) == FRIDA_DEVICE_TYPE_LOCAL) {
            generator->local_device = device;
        } else {
            g_object_unref(device);
        }
    }
    frida_unref(devices);

    if (!generator->local_device) {
        goto fail;
    }

    g_main_context_pop_thread_default(generator->ctx);
    return generator;

fail:
    g_main_context_pop_thread_default(generator->ctx);
    generator_deinit(generator);
    return NULL;
}

void generator_deinit(TokenGenerator *generator) {
    generator_deattach(generator, ATTACHMENT_IDLE_OR_INTERNAL_ERROR);

    if (generator->local_device) {
        frida_unref(generator->local_device);
    }

    frida_device_manager_close_sync(generator->manager, NULL, NULL);
    frida_unref(generator->manager);
    g_main_context_unref(generator->ctx);
    free(generator);
}

void generator_attach(TokenGenerator *generator, const char package_name[]) {
    if (generator->current_attachment.status == ATTACHMENT_ATTACHED) {
        if (strcmp(generator->current_attachment.package_name, package_name) == 0) {
            if (!frida_session_is_detached(generator->current_attachment.session)) {
                log_debug("Already attached to target app");
                return;
            }
        }

        generator_deattach(generator, ATTACHMENT_IDLE_OR_INTERNAL_ERROR);
    }

    g_main_context_push_thread_default(generator->ctx);
    GError *error = NULL;
    AttachmentStatus set_error_status = ATTACHMENT_IDLE_OR_INTERNAL_ERROR;

    log_debug("Attaching to app %s", package_name);
    generator->current_attachment = (Attachment){
        .status = ATTACHMENT_ATTACHED,
    };
    Attachment *attachment = &generator->current_attachment;

    if (package_name[0] == '/') {
        log_warn("Bad app package '%s', must not start with leading slash", package_name);
        set_error_status = ATTACHMENT_PACKAGE_NOT_INSTALLED;
        goto error;
    }

    size_t size = sizeof(generator->current_attachment.package_name);
    if (strlcpy(generator->current_attachment.package_name, package_name, size) >= size) {
        log_error("Package name too long");
        goto error;
    }

    FridaSpawnOptions *spawn_opts = frida_spawn_options_new();
    guint pid =
        frida_device_spawn_sync(generator->local_device, package_name, spawn_opts, NULL, &error);
    g_object_unref(spawn_opts);
    if (error) {
        if (strstr(error->message, "Unable to find application with identifier") != NULL) {
            log_warn("App package '%s' not installed on device", package_name);
            set_error_status = ATTACHMENT_PACKAGE_NOT_INSTALLED;
            goto error;
        }

        log_error("Failed to spawn app: %s", error->message);
        goto error;
    }

    attachment->session =
        frida_device_attach_sync(generator->local_device, pid, NULL, NULL, &error);
    if (!attachment->session) {
        log_error("Failed to attach to pid %d", pid);
        goto error;
    }

    // can this happen? (frida example checks this)
    if (frida_session_is_detached(attachment->session)) {
        log_error("Session detached prematurely");
        goto error;
    }

    FridaScriptOptions *script_opts = frida_script_options_new();
    frida_script_options_set_name(script_opts, "token");
    frida_script_options_set_runtime(script_opts, FRIDA_SCRIPT_RUNTIME_QJS);

    const char token_script[] = {
#embed "out/agent.js"
        , 0
    };

    attachment->script = frida_session_create_script_sync(
        attachment->session, token_script, script_opts, NULL, &error);
    g_object_unref(script_opts);
    if (error) {
        log_error("Failed to create script: %s", error->message);
        goto error;
    }

    g_signal_connect(
        attachment->script, "message", G_CALLBACK(on_message), &generator->current_attachment);

    frida_script_load_sync(attachment->script, NULL, &error);
    if (error) {
        log_error("Failed to load script: %s", error->message);
        goto error;
    }

    frida_device_resume_sync(generator->local_device, pid, NULL, &error);
    if (error) {
        log_error("Failed to resume app: %s", error->message);
        goto error;
    }

    log_trace("Attached to app");
cleanup:
    if (error) {
        g_error_free(error);
    }
    g_main_context_pop_thread_default(generator->ctx);
    return;

error:
    generator_deattach(generator, set_error_status);
    goto cleanup;
}

void generator_deattach(TokenGenerator *generator, AttachmentStatus set_status) {
    assert(set_status != ATTACHMENT_ATTACHED);
    Attachment *attachment = &generator->current_attachment;
    if (attachment->status != ATTACHMENT_ATTACHED) {
        return;
    }
    log_debug("Deattaching from app %s", attachment->package_name);

    g_main_context_push_thread_default(generator->ctx);
    if (attachment->script) {
        frida_script_unload_sync(attachment->script, NULL, NULL);
        frida_unref(attachment->script);
        attachment->script = NULL;
    }
    if (attachment->session) {
        frida_session_detach_sync(attachment->session, NULL, NULL);
        frida_unref(attachment->session);
        attachment->session = NULL;
    }
    g_main_context_pop_thread_default(generator->ctx);

    generator->current_attachment = (Attachment){ .status = set_status };
    log_trace("Deattached from app");
}

static gboolean on_timeout(gpointer data) {
    log_trace("on_timeout start");
    Attachment *attachment = (Attachment *)data;
    attachment->task.timed_out = true;
    attachment->task.is_done = true;
    g_main_loop_quit(attachment->task.loop);
    log_trace("on_timeout end");
    return G_SOURCE_REMOVE;
}

TaskResultType generator_run_task(TokenGenerator *generator, Task task) {
    log_trace("Running new task");
    g_main_context_push_thread_default(generator->ctx);
    TaskResultType result = TASK_INTERNAL_ERROR;

    Attachment *attachment = &generator->current_attachment;
    PendingTask pending_task = {
        .loop = g_main_loop_new(generator->ctx, FALSE),
    };

    const char *package_name;
    switch (task.tag) {
    case TASK_CLASSIC_TOKEN:
        package_name = task.as.classic_token.package_name;
        break;
    case TASK_STANDARD_WARMUP:
        package_name = task.as.standard_warmup.package_name;
        break;
    case TASK_STANDARD_TOKEN:
        package_name = task.as.standard_token.package_name;
        break;
    }

    generator_attach(generator, package_name);
    switch (attachment->status) {
    default:
        abort();
    case ATTACHMENT_IDLE_OR_INTERNAL_ERROR:
        goto cleanup;
    case ATTACHMENT_PACKAGE_NOT_INSTALLED:
        result = TASK_PACKAGE_NOT_INSTALLED;
        goto cleanup;
    case ATTACHMENT_ATTACHED:
        break;
    }

    JsonBuilder *builder = json_builder_new();

    switch (task.tag) {
    case TASK_CLASSIC_TOKEN: {
        ClassicTokenRequest req = task.as.classic_token;
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "classic_token");
        json_builder_set_member_name(builder, "packageName");
        json_builder_add_string_value(builder, req.package_name);

        json_builder_set_member_name(builder, "playCoreVersion");
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "major");
        json_builder_add_int_value(builder, req.playcore_version.major);
        json_builder_set_member_name(builder, "minor");
        json_builder_add_int_value(builder, req.playcore_version.minor);
        json_builder_set_member_name(builder, "patch");
        json_builder_add_int_value(builder, req.playcore_version.patch);

        json_builder_end_object(builder);

        json_builder_set_member_name(builder, "cloudProjectId");
        if (req.has_cloud_project_id) {
            json_builder_add_string_value(builder, req.cloud_project_id);
        } else {
            json_builder_add_string_value(builder, "");
        }

        json_builder_set_member_name(builder, "nonceB64");
        json_builder_add_string_value(builder, req.nonce_b64);

        json_builder_end_object(builder);

        break;
    }
    case TASK_STANDARD_WARMUP: {
        StandardWarmupRequest req = task.as.standard_warmup;
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "standard_warmup");
        json_builder_set_member_name(builder, "packageName");
        json_builder_add_string_value(builder, req.package_name);

        json_builder_set_member_name(builder, "playCoreVersion");
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "major");
        json_builder_add_int_value(builder, req.playcore_version.major);
        json_builder_set_member_name(builder, "minor");
        json_builder_add_int_value(builder, req.playcore_version.minor);
        json_builder_set_member_name(builder, "patch");
        json_builder_add_int_value(builder, req.playcore_version.patch);

        json_builder_end_object(builder);

        json_builder_set_member_name(builder, "cloudProjectId");
        json_builder_add_string_value(builder, req.cloud_project_id);

        json_builder_set_member_name(builder, "webViewRequestMode");
        json_builder_add_int_value(builder, req.webview_request_mode);

        json_builder_end_object(builder);
        break;
    }
    case TASK_STANDARD_TOKEN: {
        if (!attachment->is_warmed_up) {
            g_object_unref(builder);
            goto cleanup;
        }

        StandardTokenRequest req = task.as.standard_token;
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "type");
        json_builder_add_string_value(builder, "standard_token");
        json_builder_set_member_name(builder, "packageName");
        json_builder_add_string_value(builder, req.package_name);

        json_builder_set_member_name(builder, "playCoreVersion");
        json_builder_begin_object(builder);

        json_builder_set_member_name(builder, "major");
        json_builder_add_int_value(builder, req.playcore_version.major);
        json_builder_set_member_name(builder, "minor");
        json_builder_add_int_value(builder, req.playcore_version.minor);
        json_builder_set_member_name(builder, "patch");
        json_builder_add_int_value(builder, req.playcore_version.patch);

        json_builder_end_object(builder);

        json_builder_set_member_name(builder, "cloudProjectId");
        json_builder_add_string_value(builder, req.cloud_project_id);

        json_builder_set_member_name(builder, "requestHash");
        json_builder_add_string_value(builder, req.request_hash);

        json_builder_set_member_name(builder, "webViewRequestMode");
        json_builder_add_int_value(builder, req.webview_request_mode);

        json_builder_set_member_name(builder, "verdictOptOuts");
        json_builder_begin_array(builder);
        for (size_t i = 0; req.verdict_opt_out[i]; i++) {
            json_builder_add_int_value(builder, req.verdict_opt_out[i]);
        }
        json_builder_end_array(builder);

        json_builder_end_object(builder);
        break;
    }
    }

    attachment->task = pending_task;

    send_json_request(attachment->script, builder);

    guint timeout_secs = 10;
    guint watchdog = g_timeout_add_seconds(timeout_secs, on_timeout, attachment);

    log_trace("Waiting for task result");
    if (!attachment->task.is_done)
        g_main_loop_run(attachment->task.loop);
    assert(attachment->task.is_done);

    if (attachment->task.timed_out) {
        log_error("Agent timed out after %us, deattaching", timeout_secs);
        generator_deattach(generator, ATTACHMENT_IDLE_OR_INTERNAL_ERROR);
        goto cleanup;
    }
    g_source_remove(watchdog);

    log_trace("Got task result");
    result = attachment->task.result_type;
cleanup:
    g_main_loop_unref(pending_task.loop);
    g_main_context_pop_thread_default(generator->ctx);
    return result;
}

GeneratorStatus task_to_generator_result(TaskResultType result) {
    switch (result) {
    default:
        abort();
    case TASK_OK:
        return GENERATOR_OK;
    case TASK_INTERNAL_ERROR:
        return GENERATOR_INTERNAL_ERROR;
    case TASK_PACKAGE_NOT_INSTALLED:
        return GENERATOR_PACKAGE_NOT_INSTALLED;
    case TASK_INVALID_CLOUD_PROJECT_ID:
        return GENERATOR_INVALID_CLOUD_PROJECT_ID;
    case TASK_TOO_MANY_REQUESTS:
        return GENERATOR_TOO_MANY_REQUESTS;
    case TASK_STANDARD_INVALID_TOKEN_PROVIDER:
        // must be handled internally
        abort();
    }
}

GenerateResult generator_classic_token(TokenGenerator *generator, ClassicTokenRequest req) {
    g_mutex_lock(&generator->mtx);
    Task task = {
        .tag = TASK_CLASSIC_TOKEN,
        .as.classic_token = req,
    };
    TaskResultType result = generator_run_task(generator, task);
    if (result != TASK_OK) {
        g_mutex_unlock(&generator->mtx);
        return (GenerateResult){ .status = task_to_generator_result(result) };
    }

    log_debug("Generated classic token");
    GenerateResult gen_result = {
        .status = GENERATOR_OK,
        .token = generator->current_attachment.task.result_token,
    };
    g_mutex_unlock(&generator->mtx);
    return gen_result;
}

GeneratorStatus generator_standard_warmup(TokenGenerator *generator, StandardWarmupRequest req) {
    g_mutex_lock(&generator->mtx);
    Task task = {
        .tag = TASK_STANDARD_WARMUP,
        .as.standard_warmup = req,
    };
    TaskResultType result = generator_run_task(generator, task);
    if (result != TASK_OK) {
        g_mutex_unlock(&generator->mtx);
        return task_to_generator_result(result);
    }
    generator->current_attachment.is_warmed_up = true;
    log_debug("Warmed up token");
    g_mutex_unlock(&generator->mtx);
    return GENERATOR_OK;
}

GenerateResult generator_standard_token(TokenGenerator *generator, StandardTokenRequest req) {
    g_mutex_lock(&generator->mtx);
    GenerateResult result = { .status = GENERATOR_INTERNAL_ERROR };
    TaskResultType task_result;

    Task task_warmup = {
        .tag = TASK_STANDARD_WARMUP,
        .as.standard_warmup = {
            .package_name = req.package_name,
            .cloud_project_id = req.cloud_project_id,
            .playcore_version = req.playcore_version,
            .webview_request_mode = req.webview_request_mode,
        },
    };
    Task task_token = {
        .tag = TASK_STANDARD_TOKEN,
        .as.standard_token = req,
    };
    log_debug("Generating standard token");

    generator_attach(generator, req.package_name);
    switch (generator->current_attachment.status) {
    default:
        abort();
    case ATTACHMENT_IDLE_OR_INTERNAL_ERROR:
        goto cleanup;
    case ATTACHMENT_PACKAGE_NOT_INSTALLED:
        result.status = GENERATOR_PACKAGE_NOT_INSTALLED;
        goto cleanup;
    case ATTACHMENT_ATTACHED:
        break;
    }

    bool just_warmed_up = false;
    if (!generator->current_attachment.is_warmed_up) {
        log_trace("Warming up for the first time");
        if ((task_result = generator_run_task(generator, task_warmup)) != TASK_OK) {
            result.status = task_to_generator_result(task_result);
            goto cleanup;
        }
        generator->current_attachment.is_warmed_up = true;
        just_warmed_up = true;
    } else {
        log_trace("Skipping warmup");
    }

    if ((task_result = generator_run_task(generator, task_token)) != TASK_OK) {
        if (task_result != TASK_STANDARD_INVALID_TOKEN_PROVIDER) {
            result.status = task_to_generator_result(task_result);
            goto cleanup;
        }
        if (just_warmed_up) {
            log_error("Just warmed up and got invalid token provider");
            result.status = GENERATOR_INTERNAL_ERROR;
            goto cleanup;
        }

        if ((task_result = generator_run_task(generator, task_warmup)) != TASK_OK) {
            result.status = task_to_generator_result(task_result);
            goto cleanup;
        }

        if ((task_result = generator_run_task(generator, task_token)) != TASK_OK) {
            if (task_result == TASK_STANDARD_INVALID_TOKEN_PROVIDER) {
                result.status = GENERATOR_INTERNAL_ERROR;
            } else {
                result.status = task_to_generator_result(task_result);
            }
            goto cleanup;
        }
        log_debug("Generated token after provider expired");
    }

    log_debug("Generated standard token");
    result = (GenerateResult){
        .status = GENERATOR_OK,
        .token = generator->current_attachment.task.result_token,
    };

cleanup:
    g_mutex_unlock(&generator->mtx);
    return result;
}

static void send_json_request(FridaScript *script, JsonBuilder *builder) {
    JsonNode *root = json_builder_get_root(builder);

    JsonGenerator *json_generator = json_generator_new();
    json_generator_set_root(json_generator, root);

    gchar *json = json_generator_to_data(json_generator, NULL);
    frida_script_post(script, json, NULL);

    g_free(json);
    g_object_unref(json_generator);
    json_node_unref(root);
    g_object_unref(builder);
}

static void on_message(FridaScript *, const gchar *message, GBytes *, gpointer user_data) {
    log_trace("[agent] on_message start: %s", message);
    Attachment *attachment = (Attachment *)user_data;
    PendingTask *task = &attachment->task;

    JsonParser *parser = json_parser_new();
    GError *error = NULL;
    if (!json_parser_load_from_data(parser, message, -1, &error)) {
        log_error("Bad json from agent: %s", error->message);
        g_error_free(error);
        goto cleanup;
    }
    JsonObject *root = json_node_get_object(json_parser_get_root(parser));

    const char *type = json_object_get_string_member(root, "type");
    if (strcmp(type, "log") == 0) {
        const gchar *level = json_object_get_string_member(root, "level");
        const gchar *log_message = json_object_get_string_member(root, "payload");
        if (strcmp(level, "info") == 0) {
            log_debug("[agent] %s\n", log_message);
        } else {
            log_warn("[agent] %s\n", log_message);
        }

        goto cleanup;
    } else if (strcmp(type, "send") != 0) {
        log_warn("Unhandled script message: %s", message);
        goto cleanup;
    }

    JsonObject *payload = json_object_get_object_member(root, "payload");

    const char *payload_type = json_object_get_string_member_with_default(payload, "type", "");
    if (strcmp(payload_type, "result") != 0) {
        log_warn("Unhandled payload message type: %s", payload_type);
        goto cleanup;
    }

    bool is_success = json_object_get_boolean_member(payload, "isSuccess");
    if (!is_success) {
        const char *error_type = json_object_get_string_member(payload, "errorType");
        log_debug("Token failed with type %s", error_type);

        // TaskError
        if (strcmp(error_type, "too_many_requests") == 0) {
            task->result_type = TASK_TOO_MANY_REQUESTS;
        } else if (strcmp(error_type, "invalid_cloud_project_id") == 0) {
            task->result_type = TASK_INVALID_CLOUD_PROJECT_ID;
        } else if (strcmp(error_type, "standard_invalid_token_provider") == 0) {
            task->result_type = TASK_STANDARD_INVALID_TOKEN_PROVIDER;
        } else {
            task->result_type = TASK_INTERNAL_ERROR;
        }
        goto complete;
    }

    const char *token = json_object_get_string_member_with_default(payload, "token", NULL);
    if (token) {
        char *owned_token = strdup(json_object_get_string_member(payload, "token"));
        if (!owned_token) {
            log_error("Token OOM");
            goto complete;
        }
        task->result_token = owned_token;
    }

    task->result_type = TASK_OK;
complete:
    task->is_done = true;
    g_main_loop_quit(task->loop);

cleanup:
    g_object_unref(parser);
    log_trace("on_message end");
}
