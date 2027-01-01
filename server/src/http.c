#include <arpa/inet.h>
#include <asm-generic/fcntl.h>
#include <fcntl.h>
#include <unistd.h>
#include <asm-generic/errno-base.h>
#include <ctype.h>
#include <poll.h>
#include <errno.h>
#include <netinet/in.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>
#include "log.h"
#include "http.h"

// --- READER STUFF ---

static bool send_exactly(int client_fd, const char *message, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        ssize_t result = send(client_fd, message + sent, len - sent, MSG_NOSIGNAL);
        if (result <= 0) {
            if (result != 0 && errno == EINTR) {
                continue;
            }
            return false;
        }
        sent += (size_t)result;
    }
    return true;
}

#define SEND_CONSTANT(client_fd, constant)                                                         \
    send_exactly((client_fd), (constant), sizeof(constant) - 1)

#define READ_EOF (-1)
#define READ_ERROR (-2)
#define READ_OVERLOADED (-3)

static bool potentially_recv_more(HttpReader *reader) {
    if (reader->buf_cursor < reader->buf_len) {
        return true;
    }

    for (;;) {
        ssize_t result = recv(reader->client_fd, reader->buf, sizeof(reader->buf), 0);
        if (result < 0) {
            if (errno == EINTR) {
                continue;
            }
            return false;
        }
        reader->buf_len = (size_t)result;
        break;
    }

    if (reader->buf_len == 0) {
        reader->is_eof = true;
    } else {
        reader->buf_cursor = 0;
    }
    return true;
}

// If out_buf is null, then skip until crlf
static ssize_t read_until_crlf(HttpReader *reader, char *out_buf, size_t out_buf_cap) {
    size_t out_len = 0;

    while (!reader->is_eof) {
        if (!potentially_recv_more(reader)) {
            return READ_ERROR;
        }

        for (; reader->buf_cursor < reader->buf_len; reader->buf_cursor++) {
            char b = reader->buf[reader->buf_cursor];
            if (b == '\r') {
                continue; // skip
            }
            if (b == '\n') {
                // end of line
                reader->buf_cursor++;
                return (ssize_t)out_len;
            }

            if (out_len >= out_buf_cap) {
                return READ_OVERLOADED;
            }
            if (out_buf) {
                out_buf[out_len] = b;
            }
            out_len++;
        }
    }

    return READ_EOF;
}

static ssize_t read_until_delim(HttpReader *reader, char delim, char *out_buf, size_t out_buf_cap) {
    size_t out_len = 0;

    while (!reader->is_eof) {
        if (!potentially_recv_more(reader)) {
            return READ_ERROR;
        }

        for (; reader->buf_cursor < reader->buf_len; reader->buf_cursor++) {
            char b = reader->buf[reader->buf_cursor];
            if (b == delim) {
                reader->buf_cursor++;
                return (ssize_t)out_len;
            }

            if (out_len >= out_buf_cap) {
                return READ_OVERLOADED;
            }
            out_buf[out_len++] = b;
        }
    }

    return READ_EOF;
}

// READ_OVERLOADED not possible
static ssize_t read_exactly(HttpReader *reader, char *out_buf, size_t out_buf_cap) {
    if (out_buf_cap == 0) return 0;
    size_t out_len = 0;

    while (!reader->is_eof) {
        if (!potentially_recv_more(reader)) {
            return READ_ERROR;
        }

        for (; reader->buf_cursor < reader->buf_len; reader->buf_cursor++) {
            char b = reader->buf[reader->buf_cursor];
            out_buf[out_len++] = b;
            if (out_len == out_buf_cap) {
                reader->buf_cursor++;
                return (ssize_t)out_len;
            }
        }
    }

    return READ_EOF;
}

// --- RESPONSE BUILDER ---

typedef struct {
    char buf[16384];
    size_t len;
} ResponseBuilder;

static void builder_append_str(ResponseBuilder *builder, const char *str, size_t str_len) {
    if (builder->len + str_len >= sizeof(builder->buf)) {
        log_fatal("Response builder overload");
        abort();
    }
    memcpy(builder->buf + builder->len, str, str_len);
    builder->len += str_len;
}

static void builder_append_decimal(ResponseBuilder *builder, size_t value) {
    size_t available = sizeof(builder->buf) - builder->len;

    int result = snprintf(builder->buf + builder->len, available, "%zu", value);
    if (result < 0 || (size_t)result >= available) {
        log_fatal("Response builder overload");
        abort();
    }
    builder->len += (size_t)result;
}

#define BUILDER_APPEND_CONSTANT(builder, constant)                                                 \
    builder_append_str((builder), (constant), sizeof(constant) - 1)

// --- HTTP STUFF ---

void http_graceful_shutdown(int client_fd) {
    if (shutdown(client_fd, SHUT_WR) == -1) {
        return;
    }

    char garbage[4096];
    struct pollfd p = { .fd = client_fd, .events = POLLIN };
    for (int i = 0; i < 32; i++) {
        if (poll(&p, 1, 5000) <= 0) {
            break;
        }
        ssize_t n = read(client_fd, garbage, sizeof garbage);
        if (n <= 0) {
            break;
        }
    }
}

static ssize_t handle_error(ssize_t resp) {
    switch (resp) {
    case READ_EOF:
        log_warn("Client sent EOF too early");
        break;
    case READ_ERROR:
        log_warn("Client recv error: %s", strerror(errno));
        break;
    case READ_OVERLOADED:
        log_warn("Client sent too long response");
        break;
    }
    return resp;
}

HttpHead http_read_head(HttpReader *reader) {
    HttpHead head = { .result = HEAD_OK };

    if (handle_error(read_until_delim(reader, ' ', head.method, sizeof(head.method) - 1)) <= 0) {
        log_warn("Client sent no http method");
        return (HttpHead){ .result = HEAD_EOF };
    }

    ssize_t path_result =
        handle_error(read_until_delim(reader, ' ', head.path, sizeof(head.path) - 1));
    if (path_result < 0) {
        log_warn("Client sent no http path");
        return (HttpHead){ .result = HEAD_EOF };
    }
    size_t path_len = (size_t)path_result;

    if (path_len == 0 || head.path[0] != '/') {
        log_warn("Client sent invalid path: '%s'", head.path);
        return (HttpHead){ .result = HEAD_BAD_PATH };
    }

    char version[32] = { 0 };
    if (handle_error(read_until_crlf(reader, version, sizeof(version) - 1)) <= 0) {
        log_warn("Client sent no http version");
        return (HttpHead){ .result = HEAD_EOF };
    }
    if (strcmp(version, "HTTP/1.1") != 0) {
        return (HttpHead){ .result = HEAD_BAD_VERSION };
    }

    return head;
}

HttpHeader http_read_header(HttpReader *reader, char *buf, size_t buf_len) {
    ssize_t len = handle_error(read_until_crlf(reader, buf, buf_len - 1));
    if (len < 0) {
        return (HttpHeader){ .is_error = true };
    }
    if (len == 0) {
        return (HttpHeader){};
    }

    HttpHeader header = { .name = buf };
    for (size_t i = 0; i < (size_t)len; i++) {
        buf[i] = (char)tolower(buf[i]);

        if (buf[i] == ':') {
            buf[i] = '\0';
            if (i != (size_t)len - 1) {
                // Authorization: Bearer asdf\0
                // -> Authorization\0\0Bearer asdf\0
                //    ^ name           ^ value
                buf[i + 1] = '\0';
                header.value = &buf[i + 2];
                break;
            }
        }
    }

    return header;
}

bool http_read_body(HttpReader *reader, char *buf, size_t content_length) {
    ssize_t len = handle_error(read_exactly(reader, buf, content_length));
    if (len < 0) {
        return false;
    }
    if ((size_t)len != content_length) {
        return false;
    }
    buf[content_length] = '\0';
    return true;
}

bool http_respond(int client_fd, HttpResponse resp) {
    ResponseBuilder builder = { 0 };
    BUILDER_APPEND_CONSTANT(&builder, "HTTP/1.1 ");

    switch (resp.status) {
    default:
        abort();
    case HTTP_OK:
        BUILDER_APPEND_CONSTANT(&builder, "200 OK");
        break;
    case HTTP_BAD_REQUEST:
        BUILDER_APPEND_CONSTANT(&builder, "400 Bad Request");
        break;
    case HTTP_UNAUTHORIZED:
        BUILDER_APPEND_CONSTANT(&builder, "401 Unauthorized");
        break;
    case HTTP_NOT_FOUND:
        BUILDER_APPEND_CONSTANT(&builder, "404 Not Found");
        break;
    case HTTP_METHOD_NOT_ALLOWED:
        BUILDER_APPEND_CONSTANT(&builder, "405 Method Not Allowed");
        break;
    case HTTP_CONTENT_TOO_LARGE:
        BUILDER_APPEND_CONSTANT(&builder, "413 Content Too Large");
        break;
    case HTTP_TOO_MANY_REQUESTS:
        BUILDER_APPEND_CONSTANT(&builder, "429 Too Many Requests");
        break;
    case HTTP_INTERNAL_SERVER_ERROR:
        BUILDER_APPEND_CONSTANT(&builder, "500 Internal Server Error");
        break;
    case HTTP_SERVICE_UNAVAILABLE:
        BUILDER_APPEND_CONSTANT(&builder, "503 Service Unavailable");
        break;
    }

    BUILDER_APPEND_CONSTANT(&builder, "\r\nContent-Type: ");
    builder_append_str(&builder, resp.content_type, resp.content_type_len);
    BUILDER_APPEND_CONSTANT(&builder, "\r\nConnection: close\r\n");
    BUILDER_APPEND_CONSTANT(&builder, "Content-Length: ");
    builder_append_decimal(&builder, resp.body_len);
    BUILDER_APPEND_CONSTANT(&builder, "\r\n\r\n");
    builder_append_str(&builder, resp.body, resp.body_len);
    return send_exactly(client_fd, builder.buf, builder.len);
}
