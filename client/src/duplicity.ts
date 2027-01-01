// Duplicity server API documentation and TypeScript client v1.
// You can copy this code into your project and modify it to suit your needs.

export type GenericErrorCode =
    | 'unauthorized' // [401]
    | 'bad_request' // [4XX]
    | 'internal_error' // [500]
    | 'other' // [unspecified]
    ;

export type IntegrityErrorCode =
    | 'app_not_installed' // [503] app with provided packageName not installed
    | 'invalid_cloud_project_id' // [400] play integrity api returned [CLOUD_PROJECT_NUMBER_IS_INVALID](https://developer.android.com/google/play/integrity/reference/com/google/android/play/core/integrity/model/StandardIntegrityErrorCode#CLOUD_PROJECT_NUMBER_IS_INVALID)
    | 'too_many_requests' // [429] play integrity api returned [TOO_MANY_REQUESTS](https://developer.android.com/google/play/integrity/reference/com/google/android/play/core/integrity/model/StandardIntegrityErrorCode#TOO_MANY_REQUESTS)
    ;

export type ErrorResponse<T = never> = {
    type: 'error',
    errorCode: GenericErrorCode | T,
    errorMessage: string,
};

// Integrity sdk version of the app, optional but good to match the original app's
export type PlayCoreVersion = {
    major: number,
    minor: number,
    patch: number,
};

// Authorization: Bearer ${authKey}

// GET /duplicity/ping
export type PingResponse = ErrorResponse | {
    type: 'pong',
    message: string,
};

// POST /duplicity/integrity-classic-token
export type IntegrityClassicTokenRequest = {
    packageName: string,
    nonceB64: string,
    cloudProjectId?: string,
    playCoreVersion?: PlayCoreVersion,
};

export type IntegrityClassicTokenResponse = ErrorResponse<IntegrityErrorCode> | {
    type: 'token',
    token: string,
};

// POST /duplicity/integrity-standard-warmup
export type IntegrityStandardWarmupRequest = {
    packageName: string,
    cloudProjectId: string,
    playCoreVersion?: PlayCoreVersion,
    webViewRequestMode?: number,
};

export type IntegrityStandardWarmupResponse = ErrorResponse<IntegrityErrorCode> | {
    type: 'warmed_up',
};

// POST /duplicity/integrity-standard-token
export type IntegrityStandardTokenRequest = IntegrityStandardWarmupRequest & {
    requestHash: string, // max: 500 bytes
    verdictOptOut?: number[], // APP_ACCESS_RISK = 1
};

export type IntegrityStandardTokenResponse = ErrorResponse<IntegrityErrorCode> | {
    type: 'token',
    token: string,
};

// ---

export class DuplicityError<T = never> extends Error {
    readonly code: GenericErrorCode | T;

    constructor(code: GenericErrorCode | T, message: string) {
        super(`[duplicity] ${code}: ${message}`);
        this.code = code;
    }
}

type RequestOpts = {
    fetch?: typeof fetch,
    init?: RequestInit,
};

type ClientInit = {
    baseUrl: string, // http://your-device:6767/duplicity
    authKey: string,
};

export class DuplicityClient {
    #baseUrl: string;
    #authKey: string;

    constructor(init: ClientInit) {
        if (typeof init.baseUrl !== 'string') throw new Error('[duplicity] baseUrl not set');
        if (typeof init.authKey !== 'string') throw new Error('[duplicity] authKey not set');
        this.#baseUrl = init.baseUrl;
        this.#authKey = init.authKey;
    }

    /**
     * @throws {DuplicityError}
     */
    async ping(opts?: RequestOpts): Promise<Exclude<PingResponse, ErrorResponse>> {
        return this.#fetch('/ping', opts);
    }

    /**
     * @throws {DuplicityError<IntegrityErrorCode>}
     */
    async integrityClassicToken(
        req: IntegrityClassicTokenRequest,
        opts?: RequestOpts,
    ): Promise<Exclude<IntegrityClassicTokenResponse, ErrorResponse<IntegrityErrorCode>>> {
        return this.#fetch('/integrity-classic-token', opts, req);
    }

    /**
     * @throws {DuplicityError<IntegrityErrorCode>}
     */
    async integrityStandardWarmup(
        req: IntegrityStandardWarmupRequest,
        opts?: RequestOpts,
    ): Promise<Exclude<IntegrityStandardWarmupResponse, ErrorResponse<IntegrityErrorCode>>> {
        return this.#fetch('/integrity-standard-warmup', opts, req);
    }

    /**
     * @throws {DuplicityError<IntegrityErrorCode>}
     */
    async integrityStandardToken(
        req: IntegrityStandardTokenRequest,
        opts?: RequestOpts,
    ): Promise<Exclude<IntegrityStandardTokenResponse, ErrorResponse<IntegrityErrorCode>>> {
        return this.#fetch('/integrity-standard-token', opts, req);
    }

    async #fetch<T>(path: string, opts: RequestOpts | undefined, body?: any): Promise<T> {
        const headers = new Headers();
        headers.set('Authorization', `Bearer ${this.#authKey}`);

        const init: RequestInit = { headers };
        if (body) {
            init.method = 'POST';
            init.body = JSON.stringify(body);
            headers.set('Content-Type', 'application/json');
        } else {
            init.method = 'GET';
        }
        if (opts?.init) {
            Object.assign(init, opts.init);
        }

        const resp = await (opts?.fetch ?? fetch)(this.#baseUrl + path, init);
        const json = await resp.json() as ErrorResponse;
        if (json.type === 'error') {
            throw new DuplicityError(json.errorCode, json.errorMessage);
        }
        return json as T;
    }
};

