package duplicity.patches.authy

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import duplicity.patches.integrity.DuplicityUniversal

private val COMPATIBILITY = Compatibility(
    name = "Authy",
    packageName = "com.authy.authy",
    appIconColor = 0xF22E46,
    signatures = setOf("505cd63da51f198f3fb1c2950b6b46b606fec413574b967f3d86a3cf73fe0553"),
    targets = listOf(
        AppTarget(version = "27.7.2"),
    )
)

@Suppress("unused")
val authyPatch = patch(
    name = "Duplicity for Authy",
    description = "Bypass Play Integrity on Authy via Duplicity",
) {
    compatibleWith(COMPATIBILITY)
    dependsOn(DuplicityUniversal)
}
