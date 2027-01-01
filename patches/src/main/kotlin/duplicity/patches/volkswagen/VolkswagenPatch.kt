package duplicity.patches.volkswagen

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import duplicity.patches.integrity.DuplicityUniversal

private val COMPATIBILITY = Compatibility(
    name = "Volkswagen",
    packageName = "com.volkswagen.weconnect",
    appIconColor = 0x001E50,
    signatures = setOf("78f9557dd345ea2a9361cf3a1eda2e159cab99a1ad67c5d57e002990d09b1c95"),
    targets = listOf(
        AppTarget(version = "4.12.2"),
    )
)

@Suppress("unused")
val volkswagenPatch = patch(
    name = "Duplicity for Volkswagen",
    description = "Bypass Play Integrity on Volkswagen via Duplicity",
) {
    compatibleWith(COMPATIBILITY)
    dependsOn(DuplicityUniversal)
}
