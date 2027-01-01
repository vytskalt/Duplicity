// Based on https://github.com/MorpheApp/morphe-patches-library/blob/2f57b25a39e9587fbc92000b92a6492304c06586/extensions/signature/src/main/java/app/morphe/extension/signature/SignatureSpoof.java
// Modified to also spoof valid Play Store

/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches-library
 *
 * See the included NOTICE file for §7(c) terms that apply to this code.
 */

package duplicity.extension;

import android.app.ApplicationStartInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.Base64;
import android.util.Log;
import androidx.annotation.Nullable;

import java.util.List;

@SuppressWarnings({"CanBeFinal", "unused"})
public class PackageManagerSpoof {
    static String PACKAGE_NAME = "PACKAGE_NAME_PLACEHOLDER";
    static String SIGNATURE = "SIGNATURE_PLACEHOLDER";
    static Signature spoofedSignature = new Signature(Base64.decode(SIGNATURE, Base64.DEFAULT));

    /**
     * Manifest metadata the patch adds to every app it patches, holding the original signing
     * certificate of that app. Must match ORIGINAL_SIGNATURE_METADATA of the patch.
     */
    private static final String ORIGINAL_SIGNATURE_METADATA = "app.morphe.ORIGINAL_SIGNATURE";

    private static final String LOG_TAG = "duplicity";

    private static final String PLAY_CERT_HEX = "308204433082032ba003020102020900c2e08746644a308d300d06092a864886f70d01010405003074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f6964301e170d3038303832313233313333345a170d3336303130373233313333345a3074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f696430820120300d06092a864886f70d01010105000382010d00308201080282010100ab562e00d83ba208ae0a966f124e29da11f2ab56d08f58e2cca91303e9b754d372f640a71b1dcb130967624e4656a7776a92193db2e5bfb724a91e77188b0e6a47a43b33d9609b77183145ccdf7b2e586674c9e1565b1f4c6a5955bff251a63dabf9c55c27222252e875e4f8154a645f897168c0b1bfc612eabf785769bb34aa7984dc7e2ea2764cae8307d8c17154d7ee5f64a51a44a602c249054157dc02cd5f5c0e55fbef8519fbe327f0b1511692c5a06f19d18385f5c4dbc2d6b93f68cc2979c70e18ab93866b3bd5db8999552a0e3b4c99df58fb918bedc182ba35e003c1b4b10dd244a8ee24fffd333872ab5221985edab0fc0d0b145b6aa192858e79020103a381d93081d6301d0603551d0e04160414c77d8cc2211756259a7fd382df6be398e4d786a53081a60603551d2304819e30819b8014c77d8cc2211756259a7fd382df6be398e4d786a5a178a4763074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f6964820900c2e08746644a308d300c0603551d13040530030101ff300d06092a864886f70d010104050003820101006dd252ceef85302c360aaace939bcff2cca904bb5d7a1661f8ae46b2994204d0ff4a68c7ed1a531ec4595a623ce60763b167297a7ae35712c407f208f0cb109429124d7b106219c084ca3eb3f9ad5fb871ef92269a8be28bf16d44c8d9a08e6cb2f005bb3fe2cb96447e868e731076ad45b33f6009ea19c161e62641aa99271dfd5228c5c587875ddb7f452758d661f6cc0cccb7352e424cc4365c523532f7325137593c4ae341f4db41edda0d0b1071a7c440f0fe9ea01cb627ca674369d084bd2fd911ff06cdbf2cfa10dc0f893ae35762919048c7efc64c7144178342f70581c9de573af55b390dd7fdb9418631895d5f759f30112687ff621410c069308a";

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    public static PackageInfo getPackageInfo(PackageManager pm, String packageName, PackageManager.PackageInfoFlags flags) throws PackageManager.NameNotFoundException {
        try {
            return spoofSignature(pm, pm.getPackageInfo(packageName, flags));
        } catch (PackageManager.NameNotFoundException e) {
            PackageInfo info = playStorePkgMaybe(pm, packageName);
            if (info == null) throw e;
            return info;
        }
    }

    public static PackageInfo getPackageInfo(PackageManager pm, String packageName, int flags) throws PackageManager.NameNotFoundException {
        try {
            return spoofSignature(pm, pm.getPackageInfo(packageName, flags));
        } catch (PackageManager.NameNotFoundException e) {
            PackageInfo info = playStorePkgMaybe(pm, packageName);
            if (info == null) throw e;
            return info;
        }
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    public static List<PackageInfo> getInstalledPackages(PackageManager pm, PackageManager.PackageInfoFlags flags) {
        return spoofSignatures(pm, pm.getInstalledPackages(flags));
    }

    public static List<PackageInfo> getInstalledPackages(PackageManager pm, int flags) {
        return spoofSignatures(pm, pm.getInstalledPackages(flags));
    }

    public static ApplicationInfo getApplicationInfo(PackageManager pm, String packageName, int flags) throws PackageManager.NameNotFoundException {
        try {
            return pm.getApplicationInfo(packageName, flags);
        } catch (PackageManager.NameNotFoundException e) {
            ApplicationInfo info = playStoreAppMaybe(pm, packageName);
            if (info == null) throw e;
            return info;
        }
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    public static ApplicationInfo getApplicationInfo(PackageManager pm, String packageName, PackageManager.ApplicationInfoFlags flags) throws PackageManager.NameNotFoundException {
        try {
            return pm.getApplicationInfo(packageName, flags);
        } catch (PackageManager.NameNotFoundException e) {
            ApplicationInfo info = playStoreAppMaybe(pm, packageName);
            if (info == null) throw e;
            return info;
        }
    }

    @Nullable
    private static PackageInfo playStorePkgMaybe(PackageManager pm, String packageName) {
        if (!packageName.equals("com.android.vending")) {
            return null;
        }
        //Log.d(LOG_TAG, "Spoofing Play Store package :D");

        // minimal object that play integrity sdk will accept
        // TODO: make this more complete
        PackageInfo info = new PackageInfo();
        info.packageName = "com.android.vending";
        //noinspection deprecation
        info.versionCode = 85354840;
        info.applicationInfo = new ApplicationInfo();
        //noinspection deprecation
        info.signatures = new Signature[]{
                new Signature(PLAY_CERT_HEX)
        };
        return info;
    }

    @Nullable
    private static ApplicationInfo playStoreAppMaybe(PackageManager pm, String packageName) {
        if (!packageName.equals("com.android.vending")) {
            return null;
        }
        // only required thing is enabled = true
        return new ApplicationInfo();
    }

    private static List<PackageInfo> spoofSignatures(PackageManager pm, List<PackageInfo> packages) {
        for (PackageInfo info : packages) {
            spoofSignature(pm, info);
        }
        return packages;
    }

    private static PackageInfo spoofSignature(PackageManager pm, PackageInfo info) {
        if (info.packageName.equals(PACKAGE_NAME)) {
            replaceSigner(info, spoofedSignature);
        } else if (hasSigners(info)) {
            Signature original = originalSignatureOfSameKeyApp(pm, info);
            if (original != null) {
                replaceSigner(info, original);
            }
        }

        return info;
    }

    /**
     * The original certificate of another app that was also patched with this patch and is signed
     * with the same key as this app, or null for any other app. Apps of the same developer often
     * trust each other by their original certificates, and after re-signing that only works if both
     * report them. Only the user can sign an app with the key of this app, so the certificate an
     * app declares in its manifest is only trusted if it shares that key.
     */
    @Nullable
    private static Signature originalSignatureOfSameKeyApp(PackageManager pm, PackageInfo info) {
        ApplicationInfo appInfo = info.applicationInfo;
        if (appInfo == null || pm.checkSignatures(Process.myUid(), appInfo.uid) != PackageManager.SIGNATURE_MATCH) {
            return null;
        }

        Bundle metaData;
        try {
            metaData = pm.getApplicationInfo(info.packageName, PackageManager.GET_META_DATA).metaData;
        } catch (PackageManager.NameNotFoundException ex) {
            // The app was uninstalled since its package info was read.
            Log.w(LOG_TAG, "Could not read meta-data of " + info.packageName, ex);
            return null;
        }
        String signature = metaData == null ? null : metaData.getString(ORIGINAL_SIGNATURE_METADATA);
        return signature == null ? null : new Signature(Base64.decode(signature, Base64.DEFAULT));
    }

    @SuppressWarnings("deprecation")
    private static boolean hasSigners(PackageInfo info) {
        return info.signatures != null
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.signingInfo != null);
    }

    /**
     * Replaces the signer in place. For an app with one signer and no past certificates,
     * SigningInfo returns the same array for getApkContentsSigners() and
     * getSigningCertificateHistory(), so this changes both.
     */
    @SuppressWarnings("deprecation")
    private static void replaceSigner(PackageInfo info, Signature signature) {
        if (info.signatures != null && info.signatures.length > 0) {
            info.signatures[0] = signature;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (info.signingInfo != null) {
                Signature[] signaturesArray = info.signingInfo.getApkContentsSigners();
                if (signaturesArray != null && signaturesArray.length > 0) {
                    signaturesArray[0] = signature;
                }
            }
        }
    }
}