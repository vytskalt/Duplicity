package duplicity.apkverifier;

import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Set;

public final class ApkVerificationResult {
    public final boolean contentSignatureVerified;
    public final boolean sourceStampVerified;
    public final String sourceStampCertificateSha256;
    public final List<X509Certificate> signerCertificates;
    public final Set<String> contentErrors;
    public final Set<String> sourceStampErrors;
    public final Set<String> warnings;

    public ApkVerificationResult(
        boolean contentSignatureVerified,
        boolean sourceStampVerified,
        String sourceStampCertificateSha256,
        List<X509Certificate> signerCertificates,
        Set<String> contentErrors,
        Set<String> sourceStampErrors,
        Set<String> warnings
    ) {
        this.contentSignatureVerified = contentSignatureVerified;
        this.sourceStampVerified = sourceStampVerified;
        this.sourceStampCertificateSha256 = sourceStampCertificateSha256;
        this.signerCertificates = signerCertificates;
        this.contentErrors = contentErrors;
        this.sourceStampErrors = sourceStampErrors;
        this.warnings = warnings;
    }

    public boolean isValid() {
        return contentSignatureVerified && sourceStampVerified;
    }
}
