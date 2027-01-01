package duplicity.app.ui.activity

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import duplicity.app.Duplicity
import duplicity.app.R
import duplicity.app.RelayHistoryStorage
import duplicity.app.ui.DuplicityTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DuplicityTheme {
                Content()
            }
        }

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    class AppDetails(val displayName: String, val icon: ImageBitmap)

    private val appDetailsCache = LruCache<String, AppDetails>(64)

    suspend fun loadAppDetails(packageName: String): AppDetails? {
        val existingDetails = appDetailsCache.get(packageName)
        if (existingDetails != null) {
            return existingDetails
        }

        return withContext(Dispatchers.IO) {
            var info: ApplicationInfo
            var drawable: Drawable
            try {
                info = packageManager.getApplicationInfo(packageName, 0)
                drawable = packageManager.getApplicationIcon(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                return@withContext null
            }

            val bitmap = drawable.toBitmap(
                width = 192,
                height = 192,
                config = Bitmap.Config.ARGB_8888,
            ).asImageBitmap()
            val details = AppDetails(info.loadLabel(packageManager).toString(), bitmap)
            appDetailsCache.put(packageName, details)
            details
        }
    }

    @Composable
    fun Content() {
        val app = applicationContext as Duplicity
        val rev by app.historyVersion.collectAsStateWithLifecycle()
        val rows by produceState<List<RelayHistoryStorage.Row>?>(null, rev) {
            val app = applicationContext as Duplicity
            value = withContext(Dispatchers.IO) {
                app.historyStorage.getRows().toList()
            }
        }

        val appDetails by produceState<Map<String, AppDetails>?>(null, rows) {
            val data = rows
            if (data == null) {
                value = null
                return@produceState
            }
            value = data
                .asSequence()
                .map { it.event.packageName }
                .toSet()
                .map { async { it to loadAppDetails(it) } }
                .awaitAll()
                .mapNotNull { (packageName, details) -> details?.let { packageName to details } }
                .toMap()
        }

        var openDialogRow by remember { mutableStateOf(null as RelayHistoryStorage.Row?) }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(stringResource(R.string.app_name))
                    },
                    actions = {
                        IconButton(onClick = {
                            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.settings),
                                contentDescription = stringResource(R.string.title_activity_settings)
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier.padding(innerPadding).fillMaxSize(),
            ) {
                val rowsVal = rows
                val appDetailsVal = appDetails
                if (rowsVal != null && rowsVal.isEmpty()) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Text(stringResource(R.string.history_empty))
                    }
                } else if (rowsVal != null && appDetailsVal != null) {
                    LazyColumn {
                        item {
                            Text(
                                text = stringResource(R.string.relay_history),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(
                                    start = 15.dp,
                                    bottom = 10.dp,
                                    top = 15.dp,
                                ),
                            )
                        }

                        items(rowsVal) { row ->
                            HistoryEntry(
                                row = row,
                                appDetails = appDetailsVal[row.event.packageName],
                                onClick = {
                                    openDialogRow = row
                                }
                            )
                        }
                    }
                } else {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        CircularProgressIndicator()
                    }
                }
            }
        }

        openDialogRow?.let {
            EntryDialog(it, onDismissRequest = { openDialogRow = null })
        }
    }

    @Composable
    fun formatTime(epochMillis: Long): String {
        val locale = LocalConfiguration.current.locales[0]

        return remember(epochMillis, locale, this@MainActivity) {
            val zdt = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
            val is24 = android.text.format.DateFormat.is24HourFormat(this@MainActivity)
            val skeleton = if (is24) "yMMMdHm" else "yMMMdhm"
            val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
            DateTimeFormatter.ofPattern(pattern, locale).format(zdt)
        }
    }

    @Composable
    fun HistoryEntry(
        row: RelayHistoryStorage.Row,
        appDetails: AppDetails?,
        onClick: () -> Unit,
    ) {
        val timeFmt = formatTime(row.event.createdAt)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center
            ) {
                if (appDetails == null) {
                    Icon(
                        painter = painterResource(R.drawable.indeterminate),
                        contentDescription = stringResource(R.string.no_app_icon),
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Image(
                        bitmap = appDetails.icon,
                        contentDescription = null,
                        //contentScale = ContentScale.Crop,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }

            Column(modifier = Modifier.padding(horizontal = 10.dp)) {
                Text(
                    text = appDetails?.displayName ?: row.event.packageName,
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                )
                Text(
                    text = timeFmt,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                )
            }

            Box(contentAlignment = Alignment.CenterEnd, modifier = Modifier.fillMaxWidth()) {
                if (row.isSuccess) {
                    Icon(
                        painter = painterResource(R.drawable.check),
                        contentDescription = stringResource(R.string.success),
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.error),
                        contentDescription = stringResource(R.string.error),
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    @Composable
    fun EntryDialog(
        row: RelayHistoryStorage.Row,
        onDismissRequest: () -> Unit
    ) {
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()

        val jsonStr = remember(row) {
            val obj = JSONObject()

            val iso = DateTimeFormatter.ISO_INSTANT.format(
                Instant.ofEpochMilli(row.event.createdAt)
            )
            obj.put("createdAt", iso)
            obj.put("type", row.event.type.toString())
            obj.put("packageName", row.event.packageName)
            obj.put("cloudProjectId", row.event.cloudProjectId)
            obj.put("playCoreVersion", row.event.playCoreVersion.toString())
            if (row.event.type != RelayHistoryStorage.EventType.CLASSIC_TOKEN) {
                obj.put("webViewRequestMode", row.event.webviewRequestMode)
                obj.put("cacheLevel", row.event.cacheLevel)
            }
            if (row.event.type == RelayHistoryStorage.EventType.STANDARD_TOKEN) {
                obj.put("verdictOptOut", JSONArray(row.event.verdictOptOut))
            }
            when (row.event.type) {
                RelayHistoryStorage.EventType.CLASSIC_TOKEN -> {
                    obj.put("nonceB64", row.event.nonce)
                }

                RelayHistoryStorage.EventType.STANDARD_TOKEN -> {
                    obj.put("requestHash", row.event.nonce)
                }

                else -> {}
            }

            obj.put("isSuccess", row.isSuccess)
            if (row.isSuccess) {
                if (row.event.type != RelayHistoryStorage.EventType.STANDARD_WARMUP) {
                    obj.put("resultToken", row.resultToken)
                }
            } else {
                obj.put("errorCode", row.errorCode)
                obj.put("errorMessage", row.errorMessage)
            }

            obj.toString(2)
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
                    SelectionContainer(
                        modifier = Modifier
                            .heightIn(max = 400.dp)
                    ) {
                        Text(
                            text = jsonStr,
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
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("json", jsonStr)))
                                }
                            },
                            colors = ButtonDefaults.elevatedButtonColors(),
                            modifier = Modifier.padding(end = 5.dp),
                        ) {
                            Text(stringResource(R.string.copy_json))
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
