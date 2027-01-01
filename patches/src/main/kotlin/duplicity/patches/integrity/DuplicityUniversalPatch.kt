package duplicity.patches.integrity

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.all.misc.fix.changepackageinstaller.changePackageInstallerPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val APP_PKG = "duplicity.app"
private const val INTEGRITY_SERVICE_PERMISSION = "duplicity.app.permission.BIND_INTEGRITY_SERVICE"

object FingerprintBindIntegrityServiceIntent : Fingerprint(
    name = "<clinit>",
    strings = listOf(
        "com.google.android.play.core.integrityservice.BIND_INTEGRITY_SERVICE",
        "com.android.vending",
    ),
)

object FingerprintBindExpressIntegrityServiceIntent : Fingerprint(
    name = "<clinit>",
    strings = listOf(
        "com.google.android.play.core.expressintegrityservice.BIND_EXPRESS_INTEGRITY_SERVICE",
        "com.android.vending",
    ),
)

val DuplicityUniversal = patch(
    name = "Duplicity universal",
    description = "Redirect Play Integrity requests Duplicity, spoof valid Play Store and original app signature",
    default = false
) {
    dependsOn(changePackageInstallerPatch())
    dependsOn(packageManagerPatch)

    execute {
        run {
            // public static final Intent BIND_INTEGRITY_SERVICE =
            //   new Intent("com.google.android.play.core.integrityservice.BIND_INTEGRITY_SERVICE")
            //   .setPackage("com.android.vending");
            //
            // Replace com.android.vending with duplicity.app
            val match = FingerprintBindIntegrityServiceIntent.matchOrNull() ?: return@run
            val method = match.method

            val index = match.stringMatches[1].index
            val register = (method.getInstruction(index) as OneRegisterInstruction).registerA

            method.replaceInstruction(
                index,
                """
                const-string v$register, "$APP_PKG"
                """
            )
        }

        run {
            // public static final Intent BIND_EXPRESS_INTEGRITY_SERVICE =
            //   new Intent("com.google.android.play.core.expressintegrityservice.BIND_EXPRESS_INTEGRITY_SERVICE")
            //   .setPackage("com.android.vending");
            //
            // Replace com.android.vending with duplicity.app

            val match = FingerprintBindExpressIntegrityServiceIntent.matchOrNull() ?: return@run
            val method = match.method

            val index = match.stringMatches[1].index
            val register = (method.getInstruction(index) as OneRegisterInstruction).registerA

            method.replaceInstruction(
                index,
                """
                const-string v$register, "$APP_PKG"
                """
            )
        }

        resourceXml("AndroidManifest.xml").use { manifest ->
            // Add duplicity package to queries in manifest so the app can send intents to it
            if (manifest.elements("queries").none()) {
                val application = manifest.elements("application").first()
                application.parent!!.insertChild(application.index, "queries") {}
            }

            val queries = manifest.elements("queries").first()
            queries.appendChild("package") {
                setAttribute("android:name", APP_PKG)
            }

            // Give the service permission so the app so it can bind to it
            val application = manifest.elements("application").first()
            application.parent!!.insertChild(application.index, "uses-permission") {
                setAttribute("android:name", INTEGRITY_SERVICE_PERMISSION)
            }
        }
    }
}
