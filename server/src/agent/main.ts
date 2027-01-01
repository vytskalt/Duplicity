import Java from 'frida-java-bridge';
import { validateType } from './validation.ts';
import { scheduleReadyTask } from './launch.ts';

type PlayCoreVersion = {
    major: number,
    minor: number,
    patch: number,
};

type ClassicTokenRequest = {
    packageName: string,
    playCoreVersion: PlayCoreVersion,
    cloudProjectId: string, // can be empty
    nonceB64: string,
};

type StandardRequest = {
    packageName: string,
    playCoreVersion: PlayCoreVersion,
    cloudProjectId: string,
    webViewRequestMode: number,
};

type StandardTokenRequest = StandardRequest & {
    requestHash: string | null,
    verdictOptOuts: number[],
};

type StandardWarmupRequest = StandardRequest & {
};

type TaskResult = {
    token?: string,
};

type TaskError = {
    errorType: 'internal_error' | 'too_many_requests' | 'invalid_cloud_project_id' | 'standard_invalid_token_provider',
};

type TaskBase = {
    res: (result: TaskResult) => void,
    rej: (error: TaskError) => void,
};

type TaskClassicToken = TaskBase & {
    type: 'classic_token',
    req: ClassicTokenRequest,
};

type TaskStandardWarmup = TaskBase & {
    type: 'standard_warmup',
    req: StandardWarmupRequest,
};

type TaskStandardToken = TaskBase & {
    type: 'standard_token',
    req: StandardTokenRequest,
};

type Task = TaskClassicToken | TaskStandardWarmup | TaskStandardToken;

let currentTask: Task | null = null;
let warmUpSid: Int64 | null = null;

let ctx: any;
let intentBindIntegrityService: any;
let intentBindExpressIntegrityService: any;

let integrityServiceCallback: Java.MethodDispatcher;
let integrityServiceConnection: Java.MethodDispatcher;

scheduleReadyTask(() => {
    const System = Java.use('java.lang.System');
    const ArrayList = Java.use('java.util.ArrayList');
    const Integer = Java.use('java.lang.Integer');

    const Intent = Java.use('android.content.Intent');
    const ServiceConnection = Java.use('android.content.ServiceConnection');
    const Bundle = Java.use('android.os.Bundle');
    const Parcel = Java.use('android.os.Parcel');
    const Binder = Java.use('android.os.Binder');
    const IBinder = Java.use('android.os.IBinder');
    const Base64 = Java.use('android.util.Base64');
    const ActivityThread = Java.use('android.app.ActivityThread');

    ctx = ActivityThread.currentApplication().getApplicationContext();

    intentBindIntegrityService = Intent.$new('com.google.android.play.core.integrityservice.BIND_INTEGRITY_SERVICE');
    intentBindIntegrityService.setPackage('com.android.vending');

    intentBindExpressIntegrityService = Intent.$new('com.google.android.play.core.expressintegrityservice.BIND_EXPRESS_INTEGRITY_SERVICE');
    intentBindExpressIntegrityService.setPackage('com.android.vending');

    const IntegrityServiceCallback = Java.registerClass({
        name: 'duplicity.agent.IntegrityServiceCallback',
        superClass: Binder,
        methods: {
            onTransact: {
                returnType: 'boolean',
                argumentTypes: ['int', 'android.os.Parcel', 'android.os.Parcel', 'int'],
                implementation(code, data, reply, flags) {
                    try {
                        if (!currentTask) throw new Error('no current task');

                        let descriptor: string;
                        switch (currentTask.type) {
                            case 'classic_token':
                                descriptor = 'com.google.android.play.core.integrity.protocol.IIntegrityServiceCallback';
                                break;
                            case 'standard_warmup':
                            case 'standard_token':
                                descriptor = 'com.google.android.play.core.integrity.protocol.IExpressIntegrityServiceCallback';
                                break;
                            default:
                                throw new Error('unimplemented task type');
                        }

                        if (code >= IBinder.FIRST_CALL_TRANSACTION.value && code <= IBinder.LAST_CALL_TRANSACTION.value) {
                            data.enforceInterface(descriptor);
                        }

                        if (code === IBinder.INTERFACE_TRANSACTION.value) {
                            reply.writeString(descriptor);
                            return true;
                        }

                        const TRANSACTION_onRequestIntegrityToken = 2;
                        const TRANSACTION_onWarmUpExpressIntegrityToken = 2;
                        const TRANSACTION_onRequestExpressIntegrityToken = 3;

                        function handleIntegrityError(code: number) {
                            // both codes same in classic and standard
                            const TOO_MANY_REQUESTS = -8;
                            const CLOUD_PROJECT_NUMBER_IS_INVALID = -16;

                            switch (code) {
                                case CLOUD_PROJECT_NUMBER_IS_INVALID:
                                    currentTask!.rej({ errorType: 'invalid_cloud_project_id' });
                                    break;
                                case TOO_MANY_REQUESTS:
                                    currentTask!.rej({ errorType: 'too_many_requests' });
                                    break;
                                default:
                                    console.error(`Integrity error ${code}`);
                                    currentTask!.rej({ errorType: 'internal_error' });
                                    break;
                            }
                        }

                        if (currentTask.type === 'classic_token' && code === TRANSACTION_onRequestIntegrityToken) {
                            if (data.readInt() === 0) {
                                return true;
                            }
                            const bundle = Java.cast(Bundle.CREATOR.value.createFromParcel(data), Bundle);

                            const error = bundle.getInt('error');
                            if (error !== 0) {
                                handleIntegrityError(error);
                            } else {
                                const token = bundle.getString('token');
                                currentTask.res({ token });
                                //console.log('FRIDA GOT INTEGRITY TOKEN ' + token);
                            }
                        } else if (currentTask.type === 'standard_warmup' && code === TRANSACTION_onWarmUpExpressIntegrityToken) {
                            if (data.readInt() === 0) {
                                return true;
                            }
                            const bundle = Java.cast(Bundle.CREATOR.value.createFromParcel(data), Bundle);

                            const error = bundle.getInt('error');
                            if (error !== 0) {
                                handleIntegrityError(error);
                            } else {
                                warmUpSid = bundle.getLong('warm.up.sid');
                                //console.log('got warmupsid ' + warmUpSid);
                                currentTask.res({});
                            }
                        } else if (currentTask.type === 'standard_token' && code === TRANSACTION_onRequestExpressIntegrityToken) {
                            if (data.readInt() === 0) {
                                return true;
                            }
                            const bundle = Java.cast(Bundle.CREATOR.value.createFromParcel(data), Bundle);

                            const error = bundle.getInt('error');
                            if (error !== 0) {
                                const INTEGRITY_TOKEN_PROVIDER_INVALID = -19;
                                if (error == INTEGRITY_TOKEN_PROVIDER_INVALID) {
                                    currentTask!.rej({ errorType: 'standard_invalid_token_provider' });
                                } else {
                                    handleIntegrityError(error);
                                }
                            } else {
                                const token = bundle.getString('token');
                                currentTask.res({ token });
                                //console.log('FRIDA GOT standard INTEGRITY TOKEN ' + token);
                            }
                        } else {
                            return this.$super.onTransact(code, data, reply, flags);
                        }

                        ctx.unbindService(integrityServiceConnection);

                        reply.writeNoException();
                        return true;
                    } catch (err) {
                        console.error('failed to handle callback', err)
                        currentTask!.rej({ errorType: 'internal_error' });
                    }
                },
            }
        }
    });
    integrityServiceCallback = IntegrityServiceCallback.$new();

    const IntegrityServiceConnection = Java.registerClass({
        name: 'duplicity.agent.ClassicIntegrityServiceConnection',
        implements: [ServiceConnection],
        methods: {
            onServiceConnected: [{
                returnType: 'void',
                argumentTypes: ['android.content.ComponentName', 'android.os.IBinder'],
                implementation(_, service) {
                    if (!currentTask) {
                        console.error('no pending task');
                        return;
                    }

                    try {
                        const requestBundle = Bundle.$new();
                        let interfaceToken: string;
                        let code: number;

                        switch (currentTask.type) {
                            case 'classic_token': {
                                const req = currentTask.req;
                                const eventTimestamp = Bundle.$new();
                                eventTimestamp.putInt('event_type', 3);
                                eventTimestamp.putLong('event_timestamp', System.currentTimeMillis());

                                const eventTimestamps = ArrayList.$new(1);
                                eventTimestamps.add(eventTimestamp);

                                const nonce = Base64.decode.overload('java.lang.String', 'int').call(Base64, req.nonceB64, 0);

                                requestBundle.putString('package.name', req.packageName);
                                if (req.cloudProjectId !== '') {
                                    requestBundle.putLong('cloud.prj', int64(req.cloudProjectId));
                                }
                                requestBundle.putByteArray('nonce', nonce);
                                requestBundle.putInt('playcore.integrity.version.major', req.playCoreVersion.major);
                                requestBundle.putInt('playcore.integrity.version.minor', req.playCoreVersion.minor);
                                requestBundle.putInt('playcore.integrity.version.patch', req.playCoreVersion.patch);
                                requestBundle.putParcelableArrayList('event_timestamps', eventTimestamps);

                                interfaceToken = 'com.google.android.play.core.integrity.protocol.IIntegrityService';
                                const TRANSACTION_requestIntegrityToken = 2;
                                code = TRANSACTION_requestIntegrityToken;
                                break;
                            }
                            case 'standard_warmup': {
                                const req = currentTask.req;
                                const eventTimestamp = Bundle.$new();
                                eventTimestamp.putInt('event_type', 4);
                                eventTimestamp.putLong('event_timestamp', System.currentTimeMillis());

                                const eventTimestamps = ArrayList.$new(1);
                                eventTimestamps.add(eventTimestamp);

                                requestBundle.putString('package.name', req.packageName);
                                requestBundle.putLong('cloud.prj', int64(req.cloudProjectId));
                                requestBundle.putInt('playcore.integrity.version.major', req.playCoreVersion.major);
                                requestBundle.putInt('playcore.integrity.version.minor', req.playCoreVersion.minor);
                                requestBundle.putInt('playcore.integrity.version.patch', req.playCoreVersion.patch);
                                requestBundle.putInt('webview.request.mode', req.webViewRequestMode);
                                requestBundle.putInt('cache.level', 0);
                                requestBundle.putParcelableArrayList('event_timestamps', eventTimestamps);

                                interfaceToken = 'com.google.android.play.core.integrity.protocol.IExpressIntegrityService'
                                const TRANSACTION_warmUpIntegrityToken = 2;
                                code = TRANSACTION_warmUpIntegrityToken;
                                break;
                            }
                            case 'standard_token': {
                                const req = currentTask.req;
                                const eventTimestamp = Bundle.$new();
                                eventTimestamp.putInt('event_type', 5);
                                eventTimestamp.putLong('event_timestamp', System.currentTimeMillis());

                                const eventTimestamps = ArrayList.$new(1);
                                eventTimestamps.add(eventTimestamp);

                                const optOuts = ArrayList.$new();
                                req.verdictOptOuts.forEach(n => optOuts.add(Integer.$new(n | 0)));

                                requestBundle.putString('package.name', req.packageName);
                                requestBundle.putLong('cloud.prj', int64(req.cloudProjectId));
                                requestBundle.putString('nonce', req.requestHash);
                                requestBundle.putLong('warm.up.sid', warmUpSid);
                                requestBundle.putInt('playcore.integrity.version.major', req.playCoreVersion.major);
                                requestBundle.putInt('playcore.integrity.version.minor', req.playCoreVersion.minor);
                                requestBundle.putInt('playcore.integrity.version.patch', req.playCoreVersion.patch);
                                requestBundle.putInt('webview.request.mode', req.webViewRequestMode);
                                requestBundle.putIntegerArrayList('request.verdict.opt.out', optOuts);
                                requestBundle.putParcelableArrayList('event_timestamps', eventTimestamps);

                                interfaceToken = 'com.google.android.play.core.integrity.protocol.IExpressIntegrityService'
                                const TRANSACTION_requestExpressIntegrityToken = 3;
                                code = TRANSACTION_requestExpressIntegrityToken;
                                break;
                            }
                            default:
                                throw new Error('unimplemented task type');
                        }

                        const data = Parcel.obtain();
                        const reply = Parcel.obtain();
                        try {
                            data.writeInterfaceToken(interfaceToken);

                            data.writeInt(1);
                            requestBundle.writeToParcel(data, 0);

                            data.writeStrongBinder(integrityServiceCallback);

                            service.transact(code, data, reply, 0);
                            reply.readException();
                        } finally {
                            data.recycle();
                            reply.recycle();
                        }
                    } catch (err) {
                        console.error('failed to send binder callback request', err);
                        currentTask.rej({ errorType: 'internal_error' });
                    }
                }
            }, {
                // why does frida force me to implement default methods...
                returnType: 'void',
                argumentTypes: ['android.content.ComponentName', 'android.os.IBinder', 'android.app.IBinderSession'],
                implementation(name, service, _) {
                    this.onServiceConnected(name, service);
                }
            }],
            onServiceDisconnected() { },
            onBindingDied() { },
            onNullBinding() { },
        }
    });
    integrityServiceConnection = IntegrityServiceConnection.$new();
});

const BIND_AUTO_CREATE = 1;

const taskHandlers: {
    [key in Task['type']]: ((req: any) => Promise<TaskResult>)
} = {
    async classic_token(req: ClassicTokenRequest) {
        validateType(req, 'object');
        validateType(req.packageName, 'string');
        validateType(req.playCoreVersion, 'object');
        validateType(req.playCoreVersion.major, 'number');
        validateType(req.playCoreVersion.minor, 'number');
        validateType(req.playCoreVersion.patch, 'number');
        validateType(req.cloudProjectId, 'string');
        validateType(req.nonceB64, 'string');
        console.log('classic request', JSON.stringify(req));

        return new Promise((res: Task['res'], rej: Task['rej']) => {
            scheduleReadyTask(() => {
                currentTask = {
                    type: 'classic_token',
                    req,
                    res,
                    rej,
                };

                const result = ctx.bindService(intentBindIntegrityService, integrityServiceConnection, BIND_AUTO_CREATE);
                if (!result) {
                    console.error('failed to bind to service');
                    rej({ errorType: 'internal_error' });
                    return;
                }
            })
        });
    },
    async standard_warmup(req: StandardWarmupRequest) {
        validateType(req, 'object');
        validateType(req.packageName, 'string');
        validateType(req.playCoreVersion, 'object');
        validateType(req.playCoreVersion.major, 'number');
        validateType(req.playCoreVersion.minor, 'number');
        validateType(req.playCoreVersion.patch, 'number');
        validateType(req.cloudProjectId, 'string');
        validateType(req.webViewRequestMode, 'number');
        console.log('standard warmup', JSON.stringify(req));

        return new Promise((res: Task['res'], rej: Task['rej']) => {
            scheduleReadyTask(() => {
                currentTask = {
                    type: 'standard_warmup',
                    req,
                    res,
                    rej,
                };

                const result = ctx.bindService(intentBindExpressIntegrityService, integrityServiceConnection, BIND_AUTO_CREATE);
                if (!result) {
                    console.error('failed to bind to service');
                    rej({ errorType: 'internal_error' });
                    return;
                }
            });
        });
    },
    standard_token(req: StandardTokenRequest) {
        validateType(req, 'object');
        validateType(req.packageName, 'string');
        validateType(req.playCoreVersion, 'object');
        validateType(req.playCoreVersion.major, 'number');
        validateType(req.playCoreVersion.minor, 'number');
        validateType(req.playCoreVersion.patch, 'number');
        validateType(req.cloudProjectId, 'string');
        validateType(req.webViewRequestMode, 'number');
        validateType(req.verdictOptOuts, 'array');
        req.verdictOptOuts.forEach(x => validateType(x, 'number'));
        validateType(req.requestHash, ['string', 'null']);
        console.log('standard request', JSON.stringify(req));

        if (warmUpSid === null) {
            throw new Error('standard token not yet warmed up');
        }

        return new Promise((res: Task['res'], rej: Task['rej']) => {
            scheduleReadyTask(() => {
                currentTask = {
                    type: 'standard_token',
                    req,
                    res,
                    rej,
                };

                const result = ctx.bindService(intentBindExpressIntegrityService, integrityServiceConnection, BIND_AUTO_CREATE);
                if (!result) {
                    console.error('failed to bind to service');
                    rej({ errorType: 'internal_error' });
                    return;
                }
            });
        });
    },
};

for (const [type, handler] of Object.entries(taskHandlers)) {
    const callback: MessageCallback = async (req) => {
        recv(type, callback);

        let result;
        try {
            if (currentTask) {
                throw new Error(`A task is already running: ${JSON.stringify(currentTask)}`);
            }

            result = await handler(req);
        } catch (err: any) {
            let taskError: TaskError;
            if (err instanceof Error) {
                console.error(err);
                taskError = {
                    errorType: 'internal_error',
                };
            } else {
                taskError = err as TaskError;
            }
            send({ type: 'result', isSuccess: false, ...taskError });
            currentTask = null;
            return;
        }
        send({ type: 'result', isSuccess: true, ...result });
        currentTask = null;
    };
    recv(type, callback);
}

