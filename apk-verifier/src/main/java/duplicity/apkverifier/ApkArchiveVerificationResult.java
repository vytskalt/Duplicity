package duplicity.apkverifier;

import java.util.List;

public final class ApkArchiveVerificationResult {
    public final List<ArchiveApkResult> apks;
    public final List<String> errors;

    public ApkArchiveVerificationResult(List<ArchiveApkResult> apks, List<String> errors) {
        this.apks = apks;
        this.errors = errors;
    }

    public boolean isValid() {
        if (apks.isEmpty() || !errors.isEmpty()) return false;
        for (ArchiveApkResult apk : apks) {
            if (!apk.result.isValid()) return false;
        }
        return true;
    }
}
