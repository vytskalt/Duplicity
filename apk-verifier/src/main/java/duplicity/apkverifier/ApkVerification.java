package duplicity.apkverifier;

import com.android.apksig.ApkVerifier;
import com.android.apksig.SourceStampVerifier;
import com.android.apksig.apk.ApkFormatException;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ApkVerification {
    // https://github.com/GrapheneOS/platform_frameworks_base/blob/aac75494497cf4ab8b52615d167ccb4d847b9e14/core/java/android/content/pm/ApplicationInfo.java#L3214
    private static final String PLAY_STORE_SOURCE_STAMP_CERT_SHA256 =
            "3257d599a49d2c961a471ca9843f59d341a405884583fc087df4237b733bbd6d";

    private ApkVerification() {
    }

    public static ApkVerificationResult verifyApk(File apkFile) throws ApkFormatException, IOException, NoSuchAlgorithmException, CertificateEncodingException {
        final int minSdk = 24;
        ApkVerifier.Result contentResult = new ApkVerifier.Builder(apkFile)
                .setMinCheckedPlatformVersion(minSdk)
                .build()
                .verify();

        SourceStampVerifier.Result sourceStampResult = new SourceStampVerifier.Builder(apkFile)
                .setMinCheckedPlatformVersion(minSdk)
                .build()
                .verifySourceStamp(PLAY_STORE_SOURCE_STAMP_CERT_SHA256);

        SourceStampVerifier.Result.SourceStampInfo stampInfo = sourceStampResult.getSourceStampInfo();
        String sourceStampCertSha256 = stampInfo == null
                ? null
                : sha256Hex(stampInfo.getCertificate().getEncoded());
        boolean expectedDigestMatches = sourceStampCertSha256 != null
                && sourceStampCertSha256.equalsIgnoreCase(PLAY_STORE_SOURCE_STAMP_CERT_SHA256);

        Set<String> sourceStampErrors = new LinkedHashSet<>();
        addIssues(sourceStampErrors, sourceStampResult.getAllErrors());
        if (stampInfo != null) {
            addIssues(sourceStampErrors, stampInfo.getErrors());
        }
        if (sourceStampCertSha256 != null && !expectedDigestMatches) {
            sourceStampErrors.add(
                    "Source stamp certificate SHA-256 " + sourceStampCertSha256 +
                            " does not match expected " + PLAY_STORE_SOURCE_STAMP_CERT_SHA256
            );
        }
        if (!sourceStampResult.isVerified() && sourceStampErrors.isEmpty()) {
            sourceStampErrors.add("Source stamp verification failed.");
        }

        Set<String> contentErrors = new LinkedHashSet<>();
        addIssues(contentErrors, contentResult.getAllErrors());
        if (!contentResult.isVerified() && contentErrors.isEmpty()) {
            contentErrors.add("APK signature verification failed.");
        }

        Set<String> warnings = new LinkedHashSet<>();
        addIssues(warnings, contentResult.getWarnings());
        addIssues(warnings, sourceStampResult.getAllWarnings());
        if (stampInfo != null) {
            addIssues(warnings, stampInfo.getWarnings());
        }

        List<X509Certificate> signerCertificates = contentResult.getSignerCertificates();
        return new ApkVerificationResult(
                contentResult.isVerified() && !signerCertificates.isEmpty(),
                sourceStampResult.isVerified() &&
                        !sourceStampResult.containsErrors() &&
                        expectedDigestMatches,
                sourceStampCertSha256,
                signerCertificates,
                contentErrors,
                sourceStampErrors,
                warnings
        );
    }

    public static boolean isApkArchive(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            boolean hasApk = false;
            boolean hasManifest = false;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!entry.isDirectory() && name.equals("AndroidManifest.xml")) {
                    hasManifest = true;
                }
                if (!entry.isDirectory() && isApkName(name)) {
                    hasApk = true;
                }
            }
            return hasApk && !hasManifest;
        } catch (IOException e) {
            return false;
        }
    }

    // Extract every APK from XAPK archive, verify each one, and require all of them to have the same signing certificate
    public static ApkArchiveVerificationResult verifyXApk(File archiveFile) throws IOException, CertificateEncodingException {
        List<ArchiveApkResult> results = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<X509Certificate> baseSigners = null;

        File tempDir = new File(
                System.getProperty("java.io.tmpdir"),
                "apk-verifier-" + System.nanoTime()
        );
        if (!tempDir.mkdirs()) {
            throw new IOException("Could not create temporary directory: " + tempDir);
        }

        try {
            List<ExtractedApk> extractedApks = extractApks(archiveFile, tempDir);
            if (extractedApks.isEmpty()) {
                errors.add("No .apk files found in archive.");
                return new ApkArchiveVerificationResult(results, errors);
            }

            for (ExtractedApk extracted : extractedApks) {
                ApkVerificationResult result;
                try {
                    result = verifyApk(extracted.file);
                } catch (Exception e) {
                    errors.add(extracted.name + ": " + e.getMessage());
                    continue;
                }
                results.add(new ArchiveApkResult(extracted.name, result));

                if (!result.signerCertificates.isEmpty()) {
                    if (baseSigners == null) {
                        baseSigners = result.signerCertificates;
                    } else if (!sameSigners(baseSigners, result.signerCertificates)) {
                        errors.add(
                                extracted.name + ": signing certificate does not match the base APK."
                        );
                    }
                }
            }
        } finally {
            deleteRecursively(tempDir);
        }

        return new ApkArchiveVerificationResult(results, errors);
    }

    private static List<ExtractedApk> extractApks(File zipFile, File destDir) throws IOException {
        if (!destDir.isDirectory() && !destDir.mkdirs()) {
            throw new IOException("Cannot create " + destDir);
        }
        final File destCanonical = destDir.getCanonicalFile();
        final List<ExtractedApk> extracted = new ArrayList<>();

        try (ZipFile zip = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;

                String name = entry.getName();
                if (!isApkName(name)) continue;

                String relativeName = name.replace('\\', '/');
                File out = new File(destDir, relativeName);
                File outCanonical = out.getCanonicalFile();
                if (!outCanonical.toPath().startsWith(destCanonical.toPath()) ||
                        outCanonical.equals(destCanonical)) {
                    continue;
                }

                File parent = outCanonical.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create " + parent);
                }

                try (InputStream in = zip.getInputStream(entry);
                     OutputStream os = new FileOutputStream(outCanonical)) {
                    in.transferTo(os);
                }
                extracted.add(new ExtractedApk(name, outCanonical));
            }
        }
        return extracted;
    }

    private static boolean isApkName(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    private static boolean sameSigners(
            List<X509Certificate> first,
            List<X509Certificate> second
    ) throws CertificateEncodingException {
        if (first.size() != second.size()) return false;
        List<String> firstFingerprints = certificateFingerprints(first);
        List<String> secondFingerprints = certificateFingerprints(second);
        return firstFingerprints.equals(secondFingerprints);
    }

    private static List<String> certificateFingerprints(List<X509Certificate> certificates) throws CertificateEncodingException {
        List<String> fingerprints = new ArrayList<>();
        for (X509Certificate certificate : certificates) {
            fingerprints.add(sha256Hex(certificate.getEncoded()));
        }
        Collections.sort(fingerprints);
        return fingerprints;
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private static void addIssues(Collection<String> target, List<?> issues) {
        if (issues == null) return;
        for (Object issue : issues) {
            target.add(String.valueOf(issue));
        }
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                result.append(String.format("%02x", b & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static final class ExtractedApk {
        final String name;
        final File file;

        ExtractedApk(String name, File file) {
            this.name = name;
            this.file = file;
        }
    }
}
