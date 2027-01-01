package com.google.android.play.core.integrity.protocol;

import com.google.android.play.core.integrity.protocol.IIntegrityServiceCallback;
import com.google.android.play.core.integrity.protocol.IRequestDialogCallback;

interface IIntegrityService {
    oneway void requestIntegrityToken(
        in Bundle request,
        in IIntegrityServiceCallback callback
    ) = 1;

    oneway void requestDialog(
        in Bundle request,
        in IRequestDialogCallback callback
    ) = 2;
}