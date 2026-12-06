package io.github.iamliuxiaozhen.starcontrol.settings

import android.content.Context
import androidx.core.content.edit
import io.github.iamliuxiaozhen.starcontrol.protocol.Protocol

/** The PC the app talks to. Persisted so the phone reconnects after a restart. */
data class ServerSettings(
    val host: String = "",
    val port: Int = Protocol.CONTROL_PORT,
    val token: String = "",
    val autoConnect: Boolean = true,
)

/** SharedPreferences-backed settings; small enough that no database is warranted. */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("starcontrol", Context.MODE_PRIVATE)

    fun load(): ServerSettings = ServerSettings(
        host = prefs.getString(KEY_HOST, "") ?: "",
        port = prefs.getInt(KEY_PORT, Protocol.CONTROL_PORT),
        token = prefs.getString(KEY_TOKEN, "") ?: "",
        autoConnect = prefs.getBoolean(KEY_AUTO_CONNECT, true),
    )

    fun save(settings: ServerSettings) {
        prefs.edit {
            putString(KEY_HOST, settings.host)
            putInt(KEY_PORT, settings.port)
            putString(KEY_TOKEN, settings.token)
            putBoolean(KEY_AUTO_CONNECT, settings.autoConnect)
        }
    }

    private companion object {
        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_TOKEN = "token"
        const val KEY_AUTO_CONNECT = "auto_connect"
    }
}
