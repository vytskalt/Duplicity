package com.google.android.play.core.integrity.protocol;

interface IIntegrityServiceCallback {
    oneway void onRequestIntegrityToken(in Bundle response) = 1;
}