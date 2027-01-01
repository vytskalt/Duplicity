package duplicity.patches.checker

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import duplicity.patches.integrity.DuplicityUniversal

private val COMPATIBILITY = Compatibility(
    name = "Play Integrity API Checker",
    packageName = "gr.nikolasspyr.integritycheck",
    appIconColor = 0x008000,
    signatures = setOf("17952b5cf86705bade87743f5a331efe4c982bfb4da0d2fd5d70bfc235cf79e3"),
    targets = listOf(
        AppTarget(version = "2.2"),
    )
)

@Suppress("unused")
val checkerPatch = patch(
    name = "Duplicity for Play Integrity API Checker",
    description = "Test Duplicity on Play Integrity API Checker",
) {
    compatibleWith(COMPATIBILITY)
    dependsOn(DuplicityUniversal)
}
