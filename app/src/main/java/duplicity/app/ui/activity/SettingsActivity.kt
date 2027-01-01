package duplicity.app.ui.activity

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import duplicity.app.DuplicityClient
import duplicity.app.R
import duplicity.app.UserPrefs
import duplicity.app.ui.DuplicityTheme
import kotlinx.coroutines.launch
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import duplicity.apkverifier.ApkVerification
import duplicity.app.Duplicity
import duplicity.app.ui.checkUrlBlocked
import duplicity.app.ui.isValidBaseUrl
import duplicity.app.ui.verifyApk
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume

class SettingsActivity : ComponentActivity() {
    private companion object {
        const val MORPHE_PACKAGE = "app.morphe.manager"
        val MORPHE_SIGNATURES = setOf(
            "0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7"
        )
    }

    private var pendingPermission: CancellableContinuation<Boolean>? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val cont = pendingPermission
            pendingPermission = null
            if (cont != null && cont.isActive) cont.resume(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DuplicityTheme {
                Content()
            }
        }
    }

    fun openLink(link: String) {
        val intent = Intent(Intent.ACTION_VIEW, link.toUri())
        startActivity(intent)
    }

    suspend fun requestPermission(permission: String): Boolean {
        if (ContextCompat.checkSelfPermission(this, permission)
            == PackageManager.PERMISSION_GRANTED
        ) return true
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false

        return suspendCancellableCoroutine { cont ->
            pendingPermission?.cancel()
            pendingPermission = cont
            cont.invokeOnCancellation {
                if (pendingPermission === cont) pendingPermission = null
            }
            permissionLauncher.launch(permission)
        }
    }

    suspend fun pingServer(prefs: UserPrefs) {
        Log.i(Duplicity.TAG, "Pinging server")
        try {
            if (checkUrlBlocked(this, prefs.baseUrl)) {
                @SuppressLint("InlinedApi")
                if (!requestPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)) {
                    Toast.makeText(this, getString(R.string.ping_permission_nearby_devices), Toast.LENGTH_LONG).show()
                    return
                }
            }
            //delay(5.seconds)

            Log.i(Duplicity.TAG, "Pinging server ${prefs.baseUrl}")
            val server = DuplicityClient(prefs.baseUrl, prefs.authKey)
            val startTime = System.currentTimeMillis()
            val resp = server.ping()
            val elapsed = System.currentTimeMillis() - startTime
            Log.d(Duplicity.TAG, "Ping response: $resp")
            Toast.makeText(this, getString(R.string.ping_response_format, resp, elapsed), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            if (e is DuplicityClient.UserException) {
                Toast.makeText(this, getString(R.string.ping_failed_code, e.errorCode, e.errorMessage), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, getString(R.string.ping_failed_error, e.javaClass.simpleName, e.message), Toast.LENGTH_LONG).show()
            }
            Log.e(Duplicity.TAG, "Failed to ping server", e)
        }
    }

    @Composable
    fun SettingsHeader(name: String, isFirst: Boolean = false) {
        Text(
            text = name,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(
                start = 5.dp,
                bottom = 10.dp,
                top = if (!isFirst) 20.dp else 0.dp
            ),
        )
    }

    enum class EntryState {
        NORMAL,
        DISABLED,
        LOADING,
    }

    @Composable
    fun SettingsEntry(
        name: String,
        icon: Painter,
        isFirst: Boolean = false,
        isLast: Boolean = false,
        details: String = "",
        maxDetailsLines: Int = 1,
        state: EntryState = EntryState.NORMAL,
        onClick: () -> Unit
    ) {
        val top = if (isFirst) 20.dp else 5.dp
        val bottom = if (isLast) 20.dp else 5.dp
        val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)

        var modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .fillMaxWidth()
            .heightIn(min = 80.dp) // ?
        modifier = if (state == EntryState.NORMAL) {
            modifier
                .clickable(onClick = onClick)
                .background(MaterialTheme.colorScheme.surfaceContainer)
        } else {
            modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
        }
        modifier = modifier.padding(17.dp)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier,
        ) {
            Box(
                modifier = Modifier.padding(end = 17.dp),
                contentAlignment = Alignment.Center
            ) {
                if (state != EntryState.LOADING) {
                    Icon(
                        painter = icon,
                        contentDescription = name,
                        modifier = Modifier.size(30.dp),
                        tint = if (state == EntryState.DISABLED) MaterialTheme.colorScheme.primaryFixedDim else MaterialTheme.colorScheme.primary
                    )
                } else {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primaryFixedDim,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            Column {
                Text(
                    text = name,
                    color = if (state == EntryState.NORMAL) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 18.sp,
                    overflow = TextOverflow.Ellipsis
                )
                if (details != "") {
                    Text(
                        text = details,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = maxDetailsLines
                    )
                }
            }
        }

        if (!isLast) {
            Spacer(Modifier.height(3.dp))
        }
    }

    enum class MorpheStatus {
        NOT_INSTALLED,
        BAD_SIGNATURE,
        GOOD_SIGNATURE,
    }

    suspend fun queryMorpheStatus(): MorpheStatus = withContext(Dispatchers.IO) {
        val info: PackageInfo
        try {
            info = packageManager.getPackageInfo(MORPHE_PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            return@withContext MorpheStatus.NOT_INSTALLED
        }

        val signatures = info.signingInfo?.apkContentsSigners
            ?: return@withContext MorpheStatus.BAD_SIGNATURE

        val isSignatureOk = signatures.all { signature ->
            val hash = ApkVerification.sha256Hex(signature.toByteArray())
            hash in MORPHE_SIGNATURES
        }

        if (signatures.size > 0 && isSignatureOk) {
            MorpheStatus.GOOD_SIGNATURE
        } else {
            MorpheStatus.BAD_SIGNATURE
        }
    }

    suspend fun openMorphe() = withContext(Dispatchers.IO) {
        val status = queryMorpheStatus()
        when (status) {
            MorpheStatus.NOT_INSTALLED -> {
                val encoded = Uri.encode("https://github.com/MorpheApp/morphe-manager")
                val deepLink = "obtainium://add/$encoded".toUri()

                val intent = Intent(Intent.ACTION_VIEW, deepLink)
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    openLink("https://morphe.software/")
                }
            }

            MorpheStatus.BAD_SIGNATURE -> {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                intent.data = Uri.fromParts("package", MORPHE_PACKAGE, null)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }

            MorpheStatus.GOOD_SIGNATURE -> {
                val intent = packageManager.getLaunchIntentForPackage(MORPHE_PACKAGE) ?: return@withContext
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
        }
    }

    @Composable
    fun Content() {
        val scope = rememberCoroutineScope()
        val prefs = remember { UserPrefs(this@SettingsActivity) }

        var baseUrl by remember { mutableStateOf(prefs.baseUrl) }
        var showBaseDialog by remember { mutableStateOf(false) }

        var authKey by remember { mutableStateOf(prefs.authKey) }
        var showAuthDialog by remember { mutableStateOf(false) }
        val blurredAuthKey by remember(authKey) {
            derivedStateOf {
                if (authKey.length < 9) return@derivedStateOf ""
                authKey.substring(0, 3) + "..." + authKey.substring(authKey.length - 3)
            }
        }

        var isPingingServer by remember { mutableStateOf(false) }

        var morpheStatusCounter by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) {
            morpheStatusCounter++
            onPauseOrDispose {}
        }

        val morpheStatus by produceState<MorpheStatus?>(null, morpheStatusCounter) {
            value = withContext(Dispatchers.IO) {
                queryMorpheStatus()
            }
        }

        var verificationReport by remember { mutableStateOf<String?>(null) }
        var isVerifying by remember { mutableStateOf(false) }

        val verifyPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri == null || isVerifying) return@rememberLauncherForActivityResult

            scope.launch {
                isVerifying = true
                try {
                    val report = verifyApk(this@SettingsActivity, uri)
                    verificationReport = report.message
                } catch (e: IOException) {
                    Log.e(Duplicity.TAG, "Failed to copy file $uri", e)
                    Toast.makeText(
                        this@SettingsActivity,
                        getString(R.string.failed_to_copy_file, e.javaClass.simpleName, e.message),
                        Toast.LENGTH_SHORT
                    ).show()
                } finally {
                    isVerifying = false
                }
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(stringResource(R.string.title_activity_settings))
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            finish()
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.go_back)
                            )
                        }
                    }
                )

            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(20.dp)
            ) {
                SettingsHeader(stringResource(R.string.section_server), isFirst = true)
                SettingsEntry(
                    name = stringResource(R.string.set_server_url),
                    icon = painterResource(R.drawable.network_node),
                    isFirst = true,
                    details = baseUrl,
                    onClick = { showBaseDialog = true }
                )
                SettingsEntry(
                    name = stringResource(R.string.set_auth_key),
                    icon = painterResource(R.drawable.key),
                    details = blurredAuthKey,
                    onClick = { showAuthDialog = true }
                )
                SettingsEntry(
                    name = stringResource(R.string.ping_server),
                    icon = if (!isPingingServer) painterResource(R.drawable.ping_server) else painterResource(R.drawable.arrow_back),
                    isLast = true,
                    state = if (isPingingServer) EntryState.LOADING else EntryState.NORMAL,
                    onClick = {
                        if (baseUrl.isEmpty() || authKey.isEmpty()) {
                            Toast.makeText(this@SettingsActivity, getString(R.string.server_not_configured), Toast.LENGTH_SHORT).show()
                            return@SettingsEntry
                        }
                        isPingingServer = true
                        scope.launch {
                            try {
                                pingServer(prefs)
                            } finally {
                                isPingingServer = false
                            }
                        }
                    }
                )

                SettingsHeader(stringResource(R.string.section_patching))
                SettingsEntry(
                    name = stringResource(R.string.morphe_manager),
                    icon = painterResource(R.drawable.morphe_temp),
                    isFirst = true,
                    details = when (morpheStatus) {
                        null -> ""
                        MorpheStatus.NOT_INSTALLED -> stringResource(R.string.morphe_not_installed)
                        MorpheStatus.BAD_SIGNATURE -> stringResource(R.string.morphe_bad_signature)
                        MorpheStatus.GOOD_SIGNATURE -> stringResource(R.string.morphe_signature_verified)
                    },
                    maxDetailsLines = Int.MAX_VALUE,
                    onClick = {
                        scope.launch {
                            openMorphe()
                        }
                    }
                )
                SettingsEntry(
                    name = stringResource(R.string.import_duplicity_source),
                    details = when (morpheStatus) {
                        MorpheStatus.NOT_INSTALLED -> stringResource(R.string.install_morphe_first)
                        else -> ""
                    },
                    icon = painterResource(R.drawable.download),
                    state = if (morpheStatus == MorpheStatus.NOT_INSTALLED) EntryState.DISABLED else EntryState.NORMAL,
                    onClick = {
                        val url = "https://morphe.software/add-source?github=vytskalt/Duplicity".toUri()
                        startActivity(
                            Intent(Intent.ACTION_VIEW, url).setClassName(
                                "app.morphe.manager", "app.morphe.manager.MainActivity"
                            )
                        )
                    }
                )
                SettingsEntry(
                    name = stringResource(R.string.verify_apk),
                    icon = painterResource(R.drawable.fact_check),
                    isLast = true,
                    details = stringResource(R.string.verify_apk_details),
                    maxDetailsLines = Int.MAX_VALUE,
                    state = if (isVerifying) EntryState.LOADING else EntryState.NORMAL,
                    onClick = {
                        verifyPicker.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/zip",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    }
                )

                SettingsHeader(stringResource(R.string.section_history))
                SettingsEntry(
                    name = stringResource(R.string.clear_relay_history),
                    icon = painterResource(R.drawable.clear_all),
                    isFirst = true,
                    isLast = true,
                    onClick = {
                        val app = applicationContext as Duplicity
                        app.historyStorage.clearRows()
                        app.markHistoryUpdate()
                        Toast.makeText(this@SettingsActivity, getString(R.string.relay_history_cleared), Toast.LENGTH_SHORT).show()
                    }
                )

                SettingsHeader(stringResource(R.string.section_about))
                SettingsEntry(
                    name = stringResource(R.string.github_repository),
                    icon = painterResource(R.drawable.github),
                    isFirst = true,
                    isLast = true,
                    details = stringResource(R.string.github_repository_details),
                    maxDetailsLines = Int.MAX_VALUE,
                    onClick = { openLink("https://github.com/vytskalt/Duplicity") }
                )
            }
        }

        if (showBaseDialog) {
            InputDialog(
                type = DialogType.BASE_URL,
                savedValue = baseUrl,
                onSaveValue = {
                    baseUrl = it
                    prefs.baseUrl = it
                },
                onDismissRequest = { showBaseDialog = false }
            )
        }
        if (showAuthDialog) {
            InputDialog(
                type = DialogType.AUTH_KEY,
                savedValue = authKey,
                onSaveValue = {
                    authKey = it
                    prefs.authKey = it
                },
                onDismissRequest = { showAuthDialog = false }
            )
        }
        verificationReport?.let { report ->
            VerificationReportDialog(
                report = report,
                onDismissRequest = { verificationReport = null }
            )
        }
    }

    enum class DialogType {
        BASE_URL,
        AUTH_KEY
    }

    @Composable
    fun InputDialog(
        type: DialogType,
        savedValue: String,
        onSaveValue: (newValue: String) -> Unit,
        onDismissRequest: () -> Unit
    ) {
        var value by remember { mutableStateOf(savedValue) }
        var isUrlCooked by remember { mutableStateOf(false) }
        val focusRequester = remember { FocusRequester() }

        var title: String
        var placeholder: String
        when (type) {
            DialogType.BASE_URL -> {
                title = stringResource(R.string.set_base_url)
                placeholder = stringResource(R.string.base_url_placeholder)
            }

            DialogType.AUTH_KEY -> {
                title = stringResource(R.string.set_auth_key)
                placeholder = stringResource(R.string.auth_key_placeholder)
            }
        }

        Dialog(
            onDismissRequest = { onDismissRequest() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .padding(25.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(
                        text = title,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    TextField(
                        value = value,
                        onValueChange = {
                            value = it
                            isUrlCooked = false
                        },
                        placeholder = {
                            Text(
                                text = placeholder,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                        singleLine = true,
                        supportingText = {
                            if (isUrlCooked) {
                                Text(stringResource(R.string.invalid_url))
                            }
                        },
                        isError = isUrlCooked,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, bottom = 20.dp)
                            .focusRequester(focusRequester)
                    )

                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onDismissRequest()
                            },
                            colors = ButtonDefaults.elevatedButtonColors(),
                            modifier = Modifier.padding(end = 5.dp),
                        ) {
                            Text(stringResource(R.string.cancel))
                        }

                        Button(onClick = {
                            val saveValue = value.trim()
                            if (type == DialogType.BASE_URL && !isValidBaseUrl(saveValue)) {
                                isUrlCooked = true
                                return@Button
                            }
                            onSaveValue(saveValue)
                            onDismissRequest()
                        }) {
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            }
        }

        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }

    @Composable
    fun VerificationReportDialog(
        report: String,
        onDismissRequest: () -> Unit
    ) {
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()

        Dialog(
            onDismissRequest = { onDismissRequest() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .padding(25.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp)
                ) {
                    SelectionContainer(
                        modifier = Modifier
                            .heightIn(max = 400.dp)
                    ) {
                        Text(
                            text = report,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("label", report)))
                                }
                            },
                            colors = ButtonDefaults.elevatedButtonColors(),
                            modifier = Modifier.padding(end = 5.dp),
                        ) {
                            Text(stringResource(R.string.copy))
                        }

                        Button(onClick = {
                            onDismissRequest()
                        }) {
                            Text(stringResource(R.string.close))
                        }
                    }
                }
            }
        }
    }
}
