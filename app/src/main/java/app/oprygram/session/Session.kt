package app.oprygram.session

import android.content.Context
import android.content.SharedPreferences
import app.oprygram.net.ApiClient

/** Хранит токен входа и локальные настройки интерфейса/плагинов в приватной области приложения. */
object Session {
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("oprygram_session", Context.MODE_PRIVATE)
        prefs = p
        ApiClient.token = p.getString("token", null)
    }

    fun save(token: String) {
        prefs?.edit()?.putString("token", token)?.apply()
        ApiClient.token = token
    }

    fun clear() {
        prefs?.edit()?.remove("token")?.apply()
        ApiClient.token = null
    }

    fun getBool(key: String, default: Boolean): Boolean = prefs?.getBoolean(key, default) ?: default

    fun setBool(key: String, value: Boolean) {
        prefs?.edit()?.putBoolean(key, value)?.apply()
    }
}
