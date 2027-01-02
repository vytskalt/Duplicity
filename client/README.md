# client

See [src/duplicity.ts](https://github.com/vytskalt/Duplicity/blob/main/client/src/duplicity.ts) for documentation of the REST API exposed by the server module in the form of TypeScript types and a client.

## Example

Setup `.env`:

```
DUPLICITY_BASE_URL=http://your-device:port/duplicity
DUPLICITY_AUTH_KEY=...
```

Run example client (`src/main.ts`):

```shell
npm run start
```

## License

UNLICENSE (public domain)
