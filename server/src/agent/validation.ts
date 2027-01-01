// experimenting with typescript

export type JsonArray = JsonValue[];
export type JsonObject = { [key: string]: JsonValue };
export type JsonValue = string | number | boolean | null | JsonArray | JsonObject;

export type JsonTypeName<T extends JsonValue> =
    T extends string ? 'string' :
    T extends number ? 'number' :
    T extends boolean ? 'boolean' :
    T extends null ? 'null' :
    T extends JsonArray ? 'array' :
    T extends JsonObject ? 'object' :
    never;

export function validateType<T extends JsonValue>(value: T, types: JsonTypeName<T> | JsonTypeName<T>[]) {
    if (Array.isArray(types)) {
        if (types.some(t => isTypeRight(value, t))) {
            return;
        }
    } else {
        if (isTypeRight(value, types)) {
            return;
        }
    }
    throw new Error(`Expected ${types}, got ${typeof value}: ${JSON.stringify(value)}`);
}

function isTypeRight<T extends JsonValue>(value: T, type: JsonTypeName<T>): boolean {
    switch (type) {
        case 'string':
            return typeof value === 'string';
        case 'number':
            return typeof value === 'number' && !isNaN(value);
        case 'boolean':
            return typeof value === 'boolean';
        case 'null':
            return value === null;
        case 'array':
            return Array.isArray(value);
        case 'object':
            return typeof value === 'object' && value !== null;
    }
}
