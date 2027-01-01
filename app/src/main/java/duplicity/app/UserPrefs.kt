package duplicity.app

import android.content.Context
import androidx.core.content.edit

class UserPrefs(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("prefs", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("baseUrl", "") ?: ""
        set(value) = prefs.edit { putString("baseUrl", value) }

    var authKey: String
        get() = prefs.getString("authKey", "") ?: ""
        set(value) = prefs.edit { putString("authKey", value) }

    val isServerEnabled: Boolean
        get() = baseUrl.isNotEmpty() && authKey.isNotEmpty()
}