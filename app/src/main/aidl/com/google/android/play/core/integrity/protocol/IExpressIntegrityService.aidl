package com.google.android.play.core.integrity.protocol;

import com.google.android.play.core.integrity.protocol.IExpressIntegrityServiceCallback;
import com.google.android.play.core.integrity.protocol.IRequestDialogCallback;

interface IExpressIntegrityService {
   oneway void warmUpIntegrityToken(
       in Bundle request,
       in IExpressIntegrityServiceCallback callback
   ) = 1;

   oneway void requestExpressIntegrityToken(
       in Bundle request,
       in IExpressIntegrityServiceCallback callback
   ) = 2;

   oneway void legacy3(in IExpressIntegrityServiceCallback callback) = 3;
   oneway void legacy4(in IExpressIntegrityServiceCallback callback) = 4;

   oneway void requestDialog(
       in Bundle request,
       in IRequestDialogCallback callback
   ) = 5;
}