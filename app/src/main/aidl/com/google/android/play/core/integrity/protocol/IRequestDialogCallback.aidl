package com.google.android.play.core.integrity.protocol;

interface IRequestDialogCallback {
    oneway void onRequestDialog(in Bundle response) = 1;
}