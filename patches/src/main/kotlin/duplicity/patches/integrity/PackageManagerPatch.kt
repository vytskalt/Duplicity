// Based on https://github.com/MorpheApp/morphe-patches-library/blob/2f57b25a39e9587fbc92000b92a6492304c06586/patch-library/src/main/kotlin/app/morphe/patches/all/misc/fix/spoofsignature/SpoofSignaturePatch.kt
// Modified to use my own PackageManager class which also spoofs Play Store
// Also getApplicationInfo override

/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches-library/pull/61
 *
 * See the included NOTICE file for §7(c) terms that apply to this code.
 */

package duplicity.patches.integrity

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.proxy.mutableTypes.encodedValue.MutableStringEncodedValue
import app.morphe.patcher.util.writeRegister
import app.morphe.patches.all.misc.fix.spoofsignature.isCertMaybeInauthentic
import app.morphe.util.fiveRegisters
import app.morphe.util.getEndEntityCertificate
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.analysis.reflection.util.ReflectionUtils
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.Base64

const val SPOOF_CLASS_JAVA_NAME = "duplicity.extension.PackageManagerSpoof"
val SPOOF_CLASS_SMALI_NAME: String = ReflectionUtils.javaToDexName(SPOOF_CLASS_JAVA_NAME)

object SignatureSpoofCtorFingerprint : Fingerprint (
    definingClass = SPOOF_CLASS_SMALI_NAME,
    name = "<clinit>",
    filters = listOf(
        string("PACKAGE_NAME_PLACEHOLDER"),
        string("SIGNATURE_PLACEHOLDER")
    )
)

/**
 * Manifest metadata with the original signing certificate, so other apps patched with the same
 * key can report it. Must match ORIGINAL_SIGNATURE_METADATA of the extension.
 */
private const val ORIGINAL_SIGNATURE_METADATA = "app.morphe.ORIGINAL_SIGNATURE"

private lateinit var packageName: String
private lateinit var signature: String

private val getMetadataPatch = patch {
    execute {
        val cert = getEndEntityCertificate(packageMetadata.signingCertificates)

        // Failing the patch here is intentional. An APK that was already modified and re-signed
        // no longer carries the original certificate, so spoofing would report the wrong one and
        // the app's signature checks would still fail. Users must patch an unmodified original APK.
        if (isCertMaybeInauthentic(cert)) throw PatchException(
            """
                !!!
                !!! The APK provided was previously patched or unsplit
                !!!
                !!! Please provide an unmodified original APK
                !!!
            """
        )

        signature = Base64.getEncoder().encodeToString(cert.encoded)
        packageName = packageMetadata.packageName
    }
}

object GetPackageInfoFingerprint : Fingerprint (
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/content/pm/PackageManager;",
            name = "getPackageInfo",
            returnType = "Landroid/content/pm/PackageInfo;"
        )
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lduplicity/extension")
    }
)

object GetInstalledPackagesFingerprint : Fingerprint (
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/content/pm/PackageManager;",
            name = "getInstalledPackages",
            returnType = "Ljava/util/List;"
        )
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lduplicity/extension")
    }
)

object GetApplicationInfoFingerprint : Fingerprint (
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "Landroid/content/pm/PackageManager;",
            name = "getApplicationInfo",
            returnType = "Landroid/content/pm/ApplicationInfo;"
        )
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lduplicity/extension")
    }
)

val packageManagerPatch = patch {
    dependsOn(getMetadataPatch)

    extendWith("extensions/extension.mpe")

    execute {
        // Publish the original certificate in the manifest. This looks unusual, but it lets other
        // apps patched with this patch report the original certificate of this app, so apps of the
        // same developer keep trusting each other after re-signing. A certificate is public data,
        // and the extension only uses it if this app is signed with the same key as the app
        // reading it, which only the user can do.
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("application").first().appendChild("meta-data") {
                setAttribute("android:name", ORIGINAL_SIGNATURE_METADATA)
                setAttribute("android:value", signature)
            }
        }

        listOf(GetPackageInfoFingerprint, GetInstalledPackagesFingerprint, GetApplicationInfoFingerprint).forEach { fingerprint ->
            fingerprint.matchAllMethodIndicesForEach(false) { index ->
                val registers = fiveRegisters(index)
                val reference = getInstruction<FiveRegisterInstruction>(index).getReference<MethodReference>()!!
                val params = "Landroid/content/pm/PackageManager;" + reference.parameterTypes.joinToString("")

                replaceInstruction(
                    index,
                    "invoke-static { $registers }, $SPOOF_CLASS_SMALI_NAME->${reference.name}($params)${reference.returnType}"
                )
            }
        }
    }

    finalize {
        // Depending on how d8 optimizes, the static fields are either set with an initialValue
        // or hydrated in the static constructor. So we'll handle both cases just to be safe.
        mutableClassDefBy(SPOOF_CLASS_SMALI_NAME).apply {
            (staticFields.first { it.name == "PACKAGE_NAME" }.initialValue as? MutableStringEncodedValue)?.value = packageName
            (staticFields.first { it.name == "SIGNATURE" }.initialValue as? MutableStringEncodedValue)?.value = signature

            SignatureSpoofCtorFingerprint.apply {
                instructionMatchesOrNull?.first()?.also { match ->
                    method.replaceInstruction(
                        match.index,
                        "const-string v${match.instruction.writeRegister}, \"$packageName\""
                    )
                }
                instructionMatchesOrNull?.last()?.also { match ->
                    method.replaceInstruction(
                        match.index,
                        "const-string v${match.instruction.writeRegister}, \"$signature\""
                    )
                }
            }
        }
    }
}