import { DuplicityClient, DuplicityError, type IntegrityStandardWarmupRequest } from './duplicity.ts';

try {
    process.loadEnvFile();
} catch { }

const baseUrl = process.env.DUPLICITY_BASE_URL;
if (!baseUrl) {
    console.error('DUPLICITY_BASE_URL not set, please set it');
    process.exit(1);
}
const authKey = process.env.DUPLICITY_AUTH_KEY;
if (!authKey) {
    console.error('DUPLICITY_AUTH_KEY not set, please set it');
    process.exit(1);
}

const client = new DuplicityClient({ baseUrl, authKey });

try {
    const pong = await client.ping();
    console.log(pong.message);

    //const burger = await client.integrityClassicToken({
    //    packageName: 'com.mcdonalds.mobileapp',
    //    cloudProjectId: '0',
    //    nonceB64: btoa(crypto.randomUUID()), // get nonce from mcdonalds server
    //});
    //console.log(`McDonalds token: ${burger.token}`);

    // warmup is optional
    const warmup: IntegrityStandardWarmupRequest = {
        packageName: 'com.volkswagen.weconnect',
        cloudProjectId: '992914193347',
    };
    //await client.integrityStandardWarmup(warmup);
    //console.log('Warmed up Volkswagen');

    const vw = await client.integrityStandardToken({
        ...warmup,
        requestHash: crypto.randomUUID(), // get request hash from volkswagen server
    });
    console.log(`Volkswagen token: ${vw.token}`);
} catch (err) {
    // example error handling
    if (err instanceof DuplicityError && err.code === 'unauthorized') {
        console.error('DUPLICITY_AUTH_KEY is invalid, please fix it');
        process.exit(1);
    }
    console.error(err);
}
