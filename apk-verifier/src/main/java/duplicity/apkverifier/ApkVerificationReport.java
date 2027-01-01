package duplicity.apkverifier;

import java.io.File;

public final class ApkVerificationReport {
    public final boolean isValid;
    public final String message;

    public ApkVerificationReport(boolean isValid, String message) {
        this.isValid = isValid;
        this.message = message;
    }

    public static ApkVerificationReport createReport(File apkFile) {
        StringBuilder sb = new StringBuilder();
        boolean isValid;

        try {
            if (ApkVerification.isApkArchive(apkFile)) {
                ApkArchiveVerificationResult archive =
                        ApkVerification.verifyXApk(apkFile);

                sb.append("Archive: ").append(apkFile.getPath()).append('\n');
                for (ArchiveApkResult apk : archive.apks) {
                    printResult(sb, apk.name, apk.result);
                }
                for (String error : archive.errors) {
                    sb.append("  Error: ").append(error).append('\n');
                }

                isValid = archive.isValid();
            } else {
                ApkVerificationResult result = ApkVerification.verifyApk(apkFile);
                printResult(sb, apkFile.getPath(), result);
                isValid = result.isValid();
            }
        } catch (Exception e) {
            sb.append("Verification error (").append(e.getClass().getSimpleName()).append("): ").append(e.getMessage()).append('\n');
            isValid = false;
        }

        sb.append("Verdict: ").append(isValid ? "VALID" : "INVALID");
        return new ApkVerificationReport(isValid, sb.toString());
    }

    private static void printResult(StringBuilder sb, String name, ApkVerificationResult result) {
        sb.append("APK: ").append(name).append('\n');
        sb.append("Content signature: ").append(result.contentSignatureVerified ? "OK" : "FAILED").append('\n');
        for (String error : result.contentErrors) {
            sb.append("  ").append(error).append('\n');
        }

        sb.append("Play Store source stamp: ").append(result.sourceStampVerified ? "OK" : "FAILED").append('\n');
        if (result.sourceStampCertificateSha256 != null) {
            sb.append("  Source stamp certificate SHA-256: ").append(result.sourceStampCertificateSha256).append('\n');
        }
        for (String error : result.sourceStampErrors) {
            sb.append("  ").append(error).append('\n');
        }

        if (!result.warnings.isEmpty()) {
            sb.append("Warnings:\n");
            for (String warning : result.warnings) {
                sb.append("  ").append(warning).append('\n');
            }
        }
    }
}
