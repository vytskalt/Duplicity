import Java from 'frida-java-bridge';

let isReady = false;
let waitingTasks: (() => void)[] = [];

export function scheduleReadyTask(task: () => void) {
    if (isReady) {
        task();
        return;
    }
    waitingTasks.push(task);
}

function updateClassFactoryWithAppCache() {
    const ActivityThread = Java.use('android.app.ActivityThread');
    const app = ActivityThread.currentApplication();
    if (!app) {
        throw new Error('Application not yet available');
    }
    const factory = Java.ClassFactory.get(null);
    (factory as any).cacheDir = app.getCacheDir().getCanonicalPath();
    (factory as any).codeCacheDir = app.getCodeCacheDir().getCanonicalPath();
}

Java.performNow(() => {
    // the instantiateReceiver hook is being lost in volkswagen
    // and these calls appear to fix it
    Java.deoptimizeEverything();

    const ClassLoader = Java.use('java.lang.ClassLoader');

    const BroadcastReceiver = Java.use('android.content.BroadcastReceiver');
    const ContentProvider = Java.use('android.content.ContentProvider');
    const BackupAgent = Java.use('android.app.backup.BackupAgent');
    const ActivityThread = Java.use('android.app.ActivityThread');
    const Activity = Java.use('android.app.Activity');
    const Application = Java.use('android.app.Application');
    const LoadedApk = Java.use('android.app.LoadedApk');
    const AppComponentFactory = Java.use('android.app.AppComponentFactory');
    const Service = Java.use('android.app.Service');

    // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/core/java/android/app/LoadedApk.java
    // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/core/java/android/app/ActivityThread.java
    // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/core/java/android/app/Instrumentation.java
    // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/core/java/android/app/AppComponentFactory.java
    // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/core/java/android/content/pm/ApplicationInfo.java

    LoadedApk.createOrUpdateClassLoaderLocked.implementation = function() {
        // completely skip creating class loader for the app, use the system class loader instead
        // this guarantees that any attempt to load the original app's code will fail
        const system = ClassLoader.getSystemClassLoader();
        this.mDefaultClassLoader.value = system;
        this.mClassLoader.value = system;
    }

    ActivityThread.handleBindApplication.implementation = function(data: any) {
        // ensure the default AppComponentFactory is used
        data.appInfo.value.appComponentFactory.value = null;
        data.providers.value = null;
        this.handleBindApplication(data)
        Java.deoptimizeEverything();
    };

    AppComponentFactory.instantiateApplication.implementation = () => {
        //console.log('[AppComponentFactory] instantiateApplication');
        return Application.$new(); // not abstract
    };

    AppComponentFactory.instantiateActivity.implementation = () => {
        //console.log('[AppComponentFactory] instantiateActivity');
        return Activity.$new(); // not abstract
    };

    let StubBroadcastReceiver: Java.Wrapper;
    AppComponentFactory.instantiateReceiver.implementation = () => {
        if (!StubBroadcastReceiver) {
            updateClassFactoryWithAppCache();
            StubBroadcastReceiver = Java.registerClass({
                name: 'duplicity.agent.StubBroadcastReceiver',
                superClass: BroadcastReceiver,
                methods: {
                    onReceive: {
                        returnType: 'void',
                        argumentTypes: ['android.content.Context', 'android.content.Intent'],
                        implementation() { },
                    },
                },
            });
        }
        return StubBroadcastReceiver.$new();
    };

    let StubService: Java.Wrapper;
    AppComponentFactory.instantiateService.implementation = () => {
        if (!StubService) {
            updateClassFactoryWithAppCache();
            StubService = Java.registerClass({
                name: 'duplicity.agent.StubService',
                superClass: Service,
                methods: {
                    onBind: {
                        returnType: 'android.os.IBinder',
                        argumentTypes: ['android.content.Intent'],
                        implementation: () => null,
                    },
                },
            });
        }
        return StubService.$new();
    };

    let StubContentProvider: Java.Wrapper;
    AppComponentFactory.instantiateProvider.implementation = () => {
        if (!StubContentProvider) {
            updateClassFactoryWithAppCache();
            StubContentProvider = Java.registerClass({
                name: 'duplicity.agent.StubContentProvider',
                superClass: ContentProvider,
                methods: {
                    onCreate: {
                        returnType: 'boolean',
                        argumentTypes: [],
                        implementation: () => true
                    },
                    query: {
                        returnType: 'android.database.Cursor',
                        argumentTypes: [
                            'android.net.Uri',
                            '[Ljava.lang.String;',
                            'java.lang.String',
                            '[Ljava.lang.String;',
                            'java.lang.String',
                        ],
                        implementation: () => null,
                    },
                    getType: {
                        returnType: 'java.lang.String',
                        argumentTypes: ['android.net.Uri'],
                        implementation: () => null,
                    },
                    insert: {
                        returnType: 'android.net.Uri',
                        argumentTypes: ['android.net.Uri', 'android.content.ContentValues'],
                        implementation: () => null,
                    },
                    delete: {
                        returnType: 'int',
                        argumentTypes: ['android.net.Uri', 'java.lang.String', '[Ljava.lang.String;'],
                        implementation: () => null,
                    },
                    update: {
                        returnType: 'int',
                        argumentTypes: [
                            'android.net.Uri',
                            'android.content.ContentValues',
                            'java.lang.String',
                            '[Ljava.lang.String;',
                        ],
                        implementation: () => null,
                    },
                },
            });
        }
        return StubContentProvider.$new();
    };

    let StubBackupAgent: Java.Wrapper;
    AppComponentFactory.instantiateBackupAgent.implementation = () => {
        if (!StubBackupAgent) {
            updateClassFactoryWithAppCache();
            StubBackupAgent = Java.registerClass({
                name: 'duplicity.agent.StubBackupAgent',
                superClass: BackupAgent,
                methods: {
                    onBackup: {
                        returnType: 'void',
                        argumentTypes: [
                            'android.os.ParcelFileDescriptor',
                            'android.app.backup.BackupDataOutput',
                            'android.os.ParcelFileDescriptor',
                        ],
                        implementation() { },
                    },
                    onRestore: {
                        returnType: 'void',
                        argumentTypes: [
                            'android.app.backup.BackupDataInput',
                            'int',
                            'android.os.ParcelFileDescriptor',
                        ],
                        implementation() { },
                    },
                },
            });
        }
        return StubBackupAgent.$new();
    };

    Application.onCreate.implementation = function() {
        // perform sets up some application state that wasn't there before,
        // without it it doesnt work
        Java.perform(() => {
            isReady = true;
            for (const task of waitingTasks) task();
            waitingTasks = [];
        });
    };
});
