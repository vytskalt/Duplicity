#ifndef HTTP_H
#define HTTP_H
#include <stddef.h>

typedef enum {
    HTTP_OK = 200,
    HTTP_BAD_REQUEST = 400,
    HTTP_UNAUTHORIZED = 401,
    HTTP_NOT_FOUND = 404,
    HTTP_METHOD_NOT_ALLOWED = 405,
    HTTP_CONTENT_TOO_LARGE = 413,
    HTTP_TOO_MANY_REQUESTS = 429,
    HTTP_INTERNAL_SERVER_ERROR = 500,
    HTTP_SERVICE_UNAVAILABLE = 503,
} HttpStatus;

typedef struct {
    int client_fd;
    char buf[1024];
    size_t buf_cursor;
    size_t buf_len;
    bool is_eof;
} HttpReader;

typedef enum {
    HEAD_OK,
    HEAD_BAD_PATH,
    HEAD_BAD_VERSION,
    HEAD_EOF,
} HttpHeadResult;

typedef struct {
    HttpHeadResult result;
    char method[16];
    char path[256];
} HttpHead;

HttpHead http_read_head(HttpReader *reader);

typedef struct {
    bool is_error;
    char *name;
    char *value;
} HttpHeader;

// If no header, name and value is NULL
HttpHeader http_read_header(HttpReader *reader, char *buf, size_t buf_len);

// buf_len must be > content_length
bool http_read_body(HttpReader *reader, char *buf, size_t content_length);

typedef struct {
    HttpStatus status;
    const char *content_type;
    size_t content_type_len;
    const char *body;
    size_t body_len;
} HttpResponse;

bool http_respond(int client_fd, HttpResponse resp);

void http_graceful_shutdown(int client_fd);

#endif // HTTP_H
