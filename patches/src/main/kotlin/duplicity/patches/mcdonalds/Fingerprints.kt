package duplicity.patches.mcdonalds

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

object FingerprintProfileTypeMapMethod : Fingerprint(
    returnType = "Ljava/util/Map;",
    parameters = listOf(),
    strings = listOf(
        "work_profile",
        "cloned_app"
    ),
    filters = listOf(
        string("user-profile-type")
    )
)

object FingerprintProfileTypeGetKeyMethod : Fingerprint(
    classFingerprint = Fingerprint(
        name = "<clinit>",
        strings = listOf(
            "work profile",
            "WorkProfile",
            "secure folder",
            "SecureFolder"
        )
    ),
    name = "getKey",
    superclass = "Ljava/lang/Enum;",
    parameters = listOf(),
    returnType = "Ljava/lang/String;"
)

@Suppress("SdCardPath")
object FingerprintIsClonedMethod : Fingerprint(
    parameters = listOf(),
    returnType = "Z",
    strings = listOf(
        "/data/user/999/",
        "/data/data/com.ludashi.dualspace"
    )
)
