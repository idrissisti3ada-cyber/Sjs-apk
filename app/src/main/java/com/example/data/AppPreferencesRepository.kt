package com.example.data

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppSettingsState
import com.example.model.CodeMode
import com.example.model.GeneratedKeyRecord
import com.example.model.LicenseState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "codesv2_prefs")

class AppPreferencesRepository(private val context: Context) {

    // Synchronous mirror so system-bound services (Accessibility / NotificationListener)
    // have instant access immediately on cold restart without waiting for Activity startup.
    private val mirrorPrefs: SharedPreferences =
        context.getSharedPreferences("codesv2_runtime_mirror", Context.MODE_PRIVATE)

    private object Keys {
        val IS_UNLOCKED = booleanPreferencesKey("is_unlocked")
        val IS_ADMIN = booleanPreferencesKey("is_admin")
        val EXPIRES_AT_MILLIS = longPreferencesKey("expires_at_millis")
        val IS_UNLIMITED = booleanPreferencesKey("is_unlimited")
        val EXPIRED_NOTICE = booleanPreferencesKey("expired_notice")
        val ACTIVE_KEY_ID = stringPreferencesKey("active_key_id")
        val USED_KEY_IDS = stringSetPreferencesKey("used_key_ids")
        val GENERATED_KEYS_JSON = stringPreferencesKey("generated_keys_json")

        val ACTIVE_MODE = stringPreferencesKey("active_mode")
        val MONITORING_ENABLED = booleanPreferencesKey("monitoring_enabled")
        val IS_PAUSED = booleanPreferencesKey("is_paused")
        val WATCH_WHATSAPP = booleanPreferencesKey("watch_whatsapp")
        val WATCH_WHATSAPP_BUSINESS = booleanPreferencesKey("watch_whatsapp_business")
        val WATCH_INSTAGRAM = booleanPreferencesKey("watch_instagram")
        val AUTO_REDEEM = booleanPreferencesKey("auto_redeem")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val SOUND_FEEDBACK = booleanPreferencesKey("sound_feedback")
        val AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val PREFERRED_BROWSER = stringPreferencesKey("preferred_browser")
        val LAST_PROCESSED_PAGE_ID = intPreferencesKey("last_processed_page_id")
    }

    val licenseStateFlow: Flow<LicenseState> = context.dataStore.data.map { prefs ->
        val state = LicenseState(
            isUnlocked = prefs[Keys.IS_UNLOCKED] ?: false,
            isAdmin = prefs[Keys.IS_ADMIN] ?: false,
            expiresAtMillis = prefs[Keys.EXPIRES_AT_MILLIS] ?: 0L,
            isUnlimited = prefs[Keys.IS_UNLIMITED] ?: false,
            expiredNotice = prefs[Keys.EXPIRED_NOTICE] ?: false,
            activeKeyId = prefs[Keys.ACTIVE_KEY_ID]
        )
        syncLicenseMirror(state)
        state
    }

    val usedKeyIdsFlow: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[Keys.USED_KEY_IDS] ?: emptySet()
    }

    val generatedKeysFlow: Flow<List<GeneratedKeyRecord>> = context.dataStore.data.map { prefs ->
        parseGeneratedKeys(prefs[Keys.GENERATED_KEYS_JSON] ?: "[]")
    }

    val settingsFlow: Flow<AppSettingsState> = context.dataStore.data.map { prefs ->
        val modeStr = prefs[Keys.ACTIVE_MODE] ?: CodeMode.MYCODE_G7F.name
        val mode = runCatching { CodeMode.valueOf(modeStr) }.getOrDefault(CodeMode.MYCODE_G7F)
        val settings = AppSettingsState(
            activeMode = mode,
            monitoringEnabled = prefs[Keys.MONITORING_ENABLED] ?: true,
            isPaused = prefs[Keys.IS_PAUSED] ?: false,
            watchWhatsApp = prefs[Keys.WATCH_WHATSAPP] ?: true,
            watchWhatsAppBusiness = prefs[Keys.WATCH_WHATSAPP_BUSINESS] ?: true,
            watchInstagram = prefs[Keys.WATCH_INSTAGRAM] ?: true,
            autoRedeem = prefs[Keys.AUTO_REDEEM] ?: true,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            soundFeedback = prefs[Keys.SOUND_FEEDBACK] ?: false,
            autoStartOnBoot = prefs[Keys.AUTO_START_ON_BOOT] ?: true,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            preferredBrowserPackage = prefs[Keys.PREFERRED_BROWSER] ?: "com.android.chrome"
        )
        syncSettingsMirror(settings)
        settings
    }

    val lastProcessedPageIdFlow: Flow<Int?> = context.dataStore.data.map { prefs ->
        prefs[Keys.LAST_PROCESSED_PAGE_ID]
    }

    suspend fun getLicenseSnapshot(): LicenseState = licenseStateFlow.first()
    suspend fun getSettingsSnapshot(): AppSettingsState = settingsFlow.first()
    suspend fun getUsedKeyIdsSnapshot(): Set<String> = usedKeyIdsFlow.first()
    suspend fun getLastProcessedPageIdSnapshot(): Int? = lastProcessedPageIdFlow.first()

    // Fast synchronous accessors for system-bound services
    fun hasValidAccessSync(now: Long = System.currentTimeMillis()): Boolean {
        val unlocked = mirrorPrefs.getBoolean("is_unlocked", false)
        if (!unlocked) return false
        val admin = mirrorPrefs.getBoolean("is_admin", false)
        val unlimited = mirrorPrefs.getBoolean("is_unlimited", false)
        if (admin || unlimited) return true
        val expiresAt = mirrorPrefs.getLong("expires_at_millis", 0L)
        return expiresAt > 0L && now < expiresAt
    }

    fun getSettingsSync(): AppSettingsState {
        val modeStr = mirrorPrefs.getString("active_mode", CodeMode.MYCODE_G7F.name) ?: CodeMode.MYCODE_G7F.name
        val mode = runCatching { CodeMode.valueOf(modeStr) }.getOrDefault(CodeMode.MYCODE_G7F)
        return AppSettingsState(
            activeMode = mode,
            monitoringEnabled = mirrorPrefs.getBoolean("monitoring_enabled", true),
            isPaused = mirrorPrefs.getBoolean("is_paused", false),
            watchWhatsApp = mirrorPrefs.getBoolean("watch_whatsapp", true),
            watchWhatsAppBusiness = mirrorPrefs.getBoolean("watch_whatsapp_business", true),
            watchInstagram = mirrorPrefs.getBoolean("watch_instagram", true),
            autoRedeem = mirrorPrefs.getBoolean("auto_redeem", true),
            hapticFeedback = mirrorPrefs.getBoolean("haptic_feedback", true),
            soundFeedback = mirrorPrefs.getBoolean("sound_feedback", false),
            autoStartOnBoot = mirrorPrefs.getBoolean("auto_start_on_boot", true),
            darkTheme = mirrorPrefs.getBoolean("dark_theme", true),
            preferredBrowserPackage = mirrorPrefs.getString("preferred_browser", "com.android.chrome")
                ?: "com.android.chrome"
        )
    }

    suspend fun unlockAdmin() {
        val state = LicenseState(
            isUnlocked = true,
            isAdmin = true,
            expiresAtMillis = 0L,
            isUnlimited = true,
            expiredNotice = false,
            activeKeyId = "ADMIN"
        )
        syncLicenseMirror(state)
        context.dataStore.edit { prefs ->
            prefs[Keys.IS_UNLOCKED] = true
            prefs[Keys.IS_ADMIN] = true
            prefs[Keys.EXPIRES_AT_MILLIS] = 0L
            prefs[Keys.IS_UNLIMITED] = true
            prefs[Keys.EXPIRED_NOTICE] = false
            prefs[Keys.ACTIVE_KEY_ID] = "ADMIN"
        }
    }

    suspend fun unlockUserKey(keyId: String, durationSeconds: Long) {
        val now = System.currentTimeMillis()
        val isUnlimited = durationSeconds == 0L
        val expiresAt = if (isUnlimited) 0L else now + durationSeconds * 1000L
        val state = LicenseState(
            isUnlocked = true,
            isAdmin = false,
            expiresAtMillis = expiresAt,
            isUnlimited = isUnlimited,
            expiredNotice = false,
            activeKeyId = keyId
        )
        syncLicenseMirror(state)
        context.dataStore.edit { prefs ->
            val currentUsed = prefs[Keys.USED_KEY_IDS]?.toMutableSet() ?: mutableSetOf()
            currentUsed.add(keyId)
            prefs[Keys.USED_KEY_IDS] = currentUsed
            prefs[Keys.IS_UNLOCKED] = true
            prefs[Keys.IS_ADMIN] = false
            prefs[Keys.EXPIRES_AT_MILLIS] = expiresAt
            prefs[Keys.IS_UNLIMITED] = isUnlimited
            prefs[Keys.EXPIRED_NOTICE] = false
            prefs[Keys.ACTIVE_KEY_ID] = keyId
        }
    }

    suspend fun lockSession(expired: Boolean) {
        val state = LicenseState(
            isUnlocked = false,
            isAdmin = false,
            expiresAtMillis = 0L,
            isUnlimited = false,
            expiredNotice = expired,
            activeKeyId = null
        )
        syncLicenseMirror(state)
        context.dataStore.edit { prefs ->
            prefs[Keys.IS_UNLOCKED] = false
            prefs[Keys.IS_ADMIN] = false
            prefs[Keys.EXPIRES_AT_MILLIS] = 0L
            prefs[Keys.IS_UNLIMITED] = false
            prefs[Keys.EXPIRED_NOTICE] = expired
            prefs.remove(Keys.ACTIVE_KEY_ID)
        }
    }

    suspend fun clearExpiredNotice() {
        mirrorPrefs.edit().putBoolean("expired_notice", false).apply()
        context.dataStore.edit { prefs ->
            prefs[Keys.EXPIRED_NOTICE] = false
        }
    }

    suspend fun saveGeneratedKey(record: GeneratedKeyRecord) {
        context.dataStore.edit { prefs ->
            val current = parseGeneratedKeys(prefs[Keys.GENERATED_KEYS_JSON] ?: "[]").toMutableList()
            current.add(0, record)
            prefs[Keys.GENERATED_KEYS_JSON] = serializeGeneratedKeys(current.take(50))
        }
    }

    suspend fun deleteGeneratedKey(keyId: String) {
        context.dataStore.edit { prefs ->
            val current = parseGeneratedKeys(prefs[Keys.GENERATED_KEYS_JSON] ?: "[]")
                .filterNot { it.keyId == keyId }
            prefs[Keys.GENERATED_KEYS_JSON] = serializeGeneratedKeys(current)
        }
    }

    suspend fun setActiveMode(mode: CodeMode) {
        mirrorPrefs.edit().putString("active_mode", mode.name).apply()
        context.dataStore.edit { prefs -> prefs[Keys.ACTIVE_MODE] = mode.name }
    }

    suspend fun setMonitoringEnabled(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("monitoring_enabled", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.MONITORING_ENABLED] = enabled }
    }

    suspend fun setPaused(paused: Boolean) {
        mirrorPrefs.edit().putBoolean("is_paused", paused).apply()
        context.dataStore.edit { prefs -> prefs[Keys.IS_PAUSED] = paused }
    }

    suspend fun setWatchWhatsApp(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("watch_whatsapp", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.WATCH_WHATSAPP] = enabled }
    }

    suspend fun setWatchWhatsAppBusiness(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("watch_whatsapp_business", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.WATCH_WHATSAPP_BUSINESS] = enabled }
    }

    suspend fun setWatchInstagram(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("watch_instagram", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.WATCH_INSTAGRAM] = enabled }
    }

    suspend fun setAutoRedeem(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("auto_redeem", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.AUTO_REDEEM] = enabled }
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("haptic_feedback", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setSoundFeedback(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("sound_feedback", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.SOUND_FEEDBACK] = enabled }
    }

    suspend fun setAutoStartOnBoot(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("auto_start_on_boot", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.AUTO_START_ON_BOOT] = enabled }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        mirrorPrefs.edit().putBoolean("dark_theme", enabled).apply()
        context.dataStore.edit { prefs -> prefs[Keys.DARK_THEME] = enabled }
    }

    suspend fun setPreferredBrowser(packageName: String) {
        mirrorPrefs.edit().putString("preferred_browser", packageName).apply()
        context.dataStore.edit { prefs -> prefs[Keys.PREFERRED_BROWSER] = packageName }
    }

    suspend fun setLastProcessedPageId(pageId: Int) {
        context.dataStore.edit { prefs -> prefs[Keys.LAST_PROCESSED_PAGE_ID] = pageId }
    }

    private fun syncLicenseMirror(state: LicenseState) {
        mirrorPrefs.edit()
            .putBoolean("is_unlocked", state.isUnlocked)
            .putBoolean("is_admin", state.isAdmin)
            .putLong("expires_at_millis", state.expiresAtMillis)
            .putBoolean("is_unlimited", state.isUnlimited)
            .putBoolean("expired_notice", state.expiredNotice)
            .apply()
    }

    private fun syncSettingsMirror(settings: AppSettingsState) {
        mirrorPrefs.edit()
            .putString("active_mode", settings.activeMode.name)
            .putBoolean("monitoring_enabled", settings.monitoringEnabled)
            .putBoolean("is_paused", settings.isPaused)
            .putBoolean("watch_whatsapp", settings.watchWhatsApp)
            .putBoolean("watch_whatsapp_business", settings.watchWhatsAppBusiness)
            .putBoolean("watch_instagram", settings.watchInstagram)
            .putBoolean("auto_redeem", settings.autoRedeem)
            .putBoolean("haptic_feedback", settings.hapticFeedback)
            .putBoolean("sound_feedback", settings.soundFeedback)
            .putBoolean("auto_start_on_boot", settings.autoStartOnBoot)
            .putBoolean("dark_theme", settings.darkTheme)
            .putString("preferred_browser", settings.preferredBrowserPackage)
            .apply()
    }

    private fun parseGeneratedKeys(json: String): List<GeneratedKeyRecord> {
        return runCatching {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        GeneratedKeyRecord(
                            key = obj.getString("key"),
                            keyId = obj.getString("keyId"),
                            durationSeconds = obj.getLong("durationSeconds"),
                            note = obj.optString("note", ""),
                            createdAtMillis = obj.getLong("createdAtMillis")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeGeneratedKeys(records: List<GeneratedKeyRecord>): String {
        val arr = JSONArray()
        records.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("key", rec.key)
                    put("keyId", rec.keyId)
                    put("durationSeconds", rec.durationSeconds)
                    put("note", rec.note)
                    put("createdAtMillis", rec.createdAtMillis)
                }
            )
        }
        return arr.toString()
    }
}
