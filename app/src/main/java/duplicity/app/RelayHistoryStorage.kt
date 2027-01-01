package duplicity.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class RelayHistoryStorage(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext ?: ctx, DB_NAME, null, DB_VERSION) {

    enum class EventType {
        CLASSIC_TOKEN,
        STANDARD_WARMUP,
        STANDARD_TOKEN
    }

    // no outcome yet
    data class Event(
        val createdAt: Long,
        val type: EventType,

        val packageName: String,
        val cloudProjectId: Long?,
        val playCoreVersion: DuplicityClient.PlayCoreVersion,
        val webviewRequestMode: Int?,
        val cacheLevel: Int?,
        val verdictOptOut: List<Int>,
        val nonce: String?, // nonceB64 or requestHash
    )

    data class Row(
        val event: Event,

        val isSuccess: Boolean,
        val resultToken: String?,
        val errorCode: String?,
        val errorMessage: String?,
    )

    fun getRows(): Array<Row> {
        return readableDatabase
            .query(TABLE, null, null, null, null, null, ORDER_BY)
            .use { cursor ->
                val rows = ArrayList<Row>(cursor.count)
                while (cursor.moveToNext()) rows += cursor.readRow()
                rows.toTypedArray()
            }
    }

    fun insertRow(row: Row) {
        writableDatabase.insertOrThrow(TABLE, null, row.toContentValues())
    }

    fun clearRows() {
        writableDatabase.delete(TABLE, null, null)
    }

    // --- impl

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                $COL_ID                   INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_CREATED_AT           INTEGER NOT NULL,
                $COL_TYPE                 TEXT    NOT NULL,
                $COL_PACKAGE_NAME         TEXT    NOT NULL,
                $COL_CLOUD_PROJECT_ID     INTEGER,
                $COL_PLAY_CORE_MAJOR      INTEGER NOT NULL,
                $COL_PLAY_CORE_MINOR      INTEGER NOT NULL,
                $COL_PLAY_CORE_PATCH      INTEGER NOT NULL,
                $COL_WEBVIEW_REQUEST_MODE INTEGER,
                $COL_CACHE_LEVEL          INTEGER,
                $COL_VERDICT_OPT_OUT      TEXT    NOT NULL DEFAULT '',
                $COL_NONCE                TEXT,
                $COL_IS_SUCCESS           INTEGER NOT NULL,
                $COL_RESULT_TOKEN         TEXT,
                $COL_ERROR_CODE           TEXT,
                $COL_ERROR_MESSAGE        TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_${TABLE}_created_at ON $TABLE ($COL_CREATED_AT DESC, $COL_ID DESC)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    }

    private fun Cursor.readRow(): Row {
        val typeName = getString(getColumnIndexOrThrow(COL_TYPE))
        val type = EventType.valueOf(typeName)

        val event = Event(
            createdAt = getLong(getColumnIndexOrThrow(COL_CREATED_AT)),
            type = type,
            packageName = getString(getColumnIndexOrThrow(COL_PACKAGE_NAME)),
            cloudProjectId = getLongOrNull(COL_CLOUD_PROJECT_ID),
            playCoreVersion = DuplicityClient.PlayCoreVersion(
                major = getInt(getColumnIndexOrThrow(COL_PLAY_CORE_MAJOR)),
                minor = getInt(getColumnIndexOrThrow(COL_PLAY_CORE_MINOR)),
                patch = getInt(getColumnIndexOrThrow(COL_PLAY_CORE_PATCH)),
            ),
            webviewRequestMode = getIntOrNull(COL_WEBVIEW_REQUEST_MODE),
            cacheLevel = getIntOrNull(COL_CACHE_LEVEL),
            verdictOptOut = decodeIntList(getString(getColumnIndexOrThrow(COL_VERDICT_OPT_OUT))),
            nonce = getStringOrNull(COL_NONCE),
        )

        return Row(
            event = event,
            isSuccess = getInt(getColumnIndexOrThrow(COL_IS_SUCCESS)) != 0,
            resultToken = getStringOrNull(COL_RESULT_TOKEN),
            errorCode = getStringOrNull(COL_ERROR_CODE),
            errorMessage = getStringOrNull(COL_ERROR_MESSAGE),
        )
    }

    private fun Row.toContentValues(): ContentValues {
        val values = ContentValues()
        values.put(COL_CREATED_AT, event.createdAt)
        values.put(COL_TYPE, event.type.name)
        values.put(COL_PACKAGE_NAME, event.packageName)
        values.putNullable(COL_CLOUD_PROJECT_ID, event.cloudProjectId)
        values.put(COL_PLAY_CORE_MAJOR, event.playCoreVersion.major)
        values.put(COL_PLAY_CORE_MINOR, event.playCoreVersion.minor)
        values.put(COL_PLAY_CORE_PATCH, event.playCoreVersion.patch)
        values.putNullable(COL_WEBVIEW_REQUEST_MODE, event.webviewRequestMode)
        values.putNullable(COL_CACHE_LEVEL, event.cacheLevel)
        values.put(COL_VERDICT_OPT_OUT, encodeIntList(event.verdictOptOut))
        values.putNullable(COL_NONCE, event.nonce)
        values.put(COL_IS_SUCCESS, if (isSuccess) 1 else 0)
        values.putNullable(COL_RESULT_TOKEN, resultToken)
        values.putNullable(COL_ERROR_CODE, errorCode)
        values.putNullable(COL_ERROR_MESSAGE, errorMessage)
        return values
    }

    private fun ContentValues.putNullable(key: String, value: Long?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullable(key: String, value: Int?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullable(key: String, value: String?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun Cursor.getLongOrNull(column: String): Long? {
        val i = getColumnIndexOrThrow(column)
        return if (isNull(i)) null else getLong(i)
    }

    private fun Cursor.getIntOrNull(column: String): Int? {
        val i = getColumnIndexOrThrow(column)
        return if (isNull(i)) null else getInt(i)
    }

    private fun Cursor.getStringOrNull(column: String): String? {
        val i = getColumnIndexOrThrow(column)
        return if (isNull(i)) null else getString(i)
    }

    private fun encodeIntList(list: List<Int>): String {
        return list.joinToString(",")
    }

    private fun decodeIntList(raw: String?): List<Int> {
        return raw?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?: emptyList()
    }

    private companion object {
        const val DB_NAME = "history.db"
        const val DB_VERSION = 1

        const val TABLE = "history"

        const val COL_ID = "_id"
        const val COL_CREATED_AT = "created_at"
        const val COL_TYPE = "type"
        const val COL_PACKAGE_NAME = "package_name"
        const val COL_CLOUD_PROJECT_ID = "cloud_project_id"
        const val COL_PLAY_CORE_MAJOR = "play_core_version_major"
        const val COL_PLAY_CORE_MINOR = "play_core_version_minor"
        const val COL_PLAY_CORE_PATCH = "play_core_version_patch"
        const val COL_WEBVIEW_REQUEST_MODE = "webview_request_mode"
        const val COL_CACHE_LEVEL = "cache_level"
        const val COL_VERDICT_OPT_OUT = "verdict_opt_out"
        const val COL_NONCE = "nonce"
        const val COL_IS_SUCCESS = "is_success"
        const val COL_RESULT_TOKEN = "result_token"
        const val COL_ERROR_CODE = "error_code"
        const val COL_ERROR_MESSAGE = "error_message"

        const val ORDER_BY = "$COL_CREATED_AT DESC, $COL_ID DESC"
    }
}