package com.google.android.play.core.integrity.protocol;

interface IExpressIntegrityServiceCallback {
    oneway void onWarmUpExpressIntegrityToken(in Bundle response) = 1;
    oneway void onRequestExpressIntegrityToken(in Bundle response) = 2;

    oneway void legacy3() = 3;
    oneway void legacy4() = 4;
}