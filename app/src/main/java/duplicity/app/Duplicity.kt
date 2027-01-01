package duplicity.app

import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class Duplicity : Application() {
    companion object {
        const val TAG = "Duplicity"
    }

    val historyStorage: RelayHistoryStorage by lazy { RelayHistoryStorage(this) }
    val historyVersion = MutableStateFlow(0)

    fun markHistoryUpdate() {
        historyVersion.update { it + 1 }
    }
}