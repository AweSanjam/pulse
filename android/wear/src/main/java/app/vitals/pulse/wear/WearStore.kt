package app.vitals.pulse.wear

import android.content.Context
import android.net.Uri
import android.util.Log
import app.vitals.pulse.data.Snapshot
import app.vitals.pulse.sync.WearPaths
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The week the phone last sent, kept on the watch so it opens instantly and works out of
 * Bluetooth range. The watch never reads sensors itself: the phone app is the only source.
 */
object WearStore {
    private const val TAG = "PulseWear"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _snap = MutableStateFlow<Snapshot?>(null)
    val snap: StateFlow<Snapshot?> = _snap
    private val _phone = MutableStateFlow<String?>(null)
    /** Connected phone's name, or null when out of range. */
    val phone: StateFlow<String?> = _phone

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pulse_wear", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        if (_snap.value == null) _snap.value = Snapshot.fromJson(prefs(ctx).getString("week", null))
    }

    fun save(ctx: Context, json: String?) {
        val s = Snapshot.fromJson(json) ?: return
        if ((_snap.value?.updated ?: 0) > s.updated) return
        prefs(ctx).edit().putString("week", json).apply()
        _snap.value = s
    }

    /** On open: read whatever the phone last published, then ask it for a fresh read. */
    fun pull(ctx: Context) {
        val app = ctx.applicationContext
        load(app)
        scope.launch {
            runCatching {
                val items = Tasks.await(Wearable.getDataClient(app).getDataItems(Uri.parse("wear://*${WearPaths.WEEK}")))
                items.forEach { save(app, DataMapItem.fromDataItem(it).dataMap.getString("json")) }
                items.release()
                val nodes = Tasks.await(Wearable.getNodeClient(app).connectedNodes)
                _phone.value = nodes.firstOrNull()?.displayName
                nodes.forEach { Tasks.await(Wearable.getMessageClient(app).sendMessage(it.id, WearPaths.REFRESH, ByteArray(0))) }
            }.onFailure { Log.w(TAG, "pull failed: ${it.message}") }
        }
    }
}

class WeekListener : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { e ->
            if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == WearPaths.WEEK)
                WearStore.save(this, DataMapItem.fromDataItem(e.dataItem).dataMap.getString("json"))
        }
    }
}
