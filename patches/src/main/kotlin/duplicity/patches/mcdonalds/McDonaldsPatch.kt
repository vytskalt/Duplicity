package duplicity.patches.mcdonalds

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.returnEarly
import duplicity.patches.integrity.DuplicityUniversal

private val COMPATIBILITY = Compatibility(
    name = "McDonald's",
    packageName = "com.mcdonalds.mobileapp",
    appIconColor = 0xFECB00,
    signatures = setOf("392db11ddc91594b2bc7c0b05d75175f466c3495c7345a0bcd77df70380458b0"),
    targets = listOf(
        AppTarget(version = "3.55.1"),
    )
)

@Suppress("unused")
val mcDonaldsPatch = patch(
    name = "Duplicity for McDonald's",
) {
    compatibleWith(COMPATIBILITY)
    dependsOn(DuplicityUniversal)

    execute {
        run {
            // Override detected profile type to be "normal"
            // Otherwise mcdonalds wont let you use it from other profiles
            val match = FingerprintProfileTypeMapMethod.match()
            val method = match.method

            for (m in match.stringMatches) {
                method.replaceInstruction(
                    m.index,
                    """
                    const-string p0, "normal"
                    """
                )
            }
        }

        run {
            // Same thing, in a different place
            val match = FingerprintProfileTypeGetKeyMethod.match()
            match.method.returnEarly("normal")
        }

        run {
            // This method checks some heuristics
            // whether the device is running in a "cloned" environment, which also detects profiles.
            // Early return false
            val match = FingerprintIsClonedMethod.match()
            match.method.returnEarly(false)
        }
    }
}
