package duplicity.apkverifier;

import java.io.File;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: apk-verifier <apk-or-xapk>");
            System.exit(2);
        }

        File apkFile = new File(args[0]);
        if (!apkFile.isFile()) {
            System.err.println("APK not found: " + apkFile.getPath());
            System.exit(2);
        }

        ApkVerificationReport report = ApkVerificationReport.createReport(apkFile);
        System.out.println(report.message);
        System.exit(report.isValid ? 0 : 1);
    }
}
