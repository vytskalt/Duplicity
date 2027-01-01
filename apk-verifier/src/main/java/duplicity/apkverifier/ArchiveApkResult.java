package duplicity.apkverifier;

public final class ArchiveApkResult {
    public final String name;
    public final ApkVerificationResult result;

    public ArchiveApkResult(String name, ApkVerificationResult result) {
        this.name = name;
        this.result = result;
    }
}
