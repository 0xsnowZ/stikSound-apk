package app.stiksound.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.stiksound.core.domain.LibraryConsent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.stikPrefs: DataStore<Preferences> by preferencesDataStore(name = "stiksound_prefs")

@Singleton
class SettingsDataStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private object Keys {
        val CONSENT = stringPreferencesKey("library_consent")
        val AUTO_SAVE = booleanPreferencesKey("library_auto_save")
        val LOCALE = stringPreferencesKey("app_locale")
        val UPDATE_CHECK_ENABLED = booleanPreferencesKey("update_check_enabled")
        val UPDATE_LAST_CHECK = longPreferencesKey("update_last_check_ms")
        val UPDATE_CACHED_VERSION = stringPreferencesKey("update_cached_version")
        val UPDATE_CACHED_URL = stringPreferencesKey("update_cached_url")
    }

    val consentFlow: Flow<LibraryConsent> = context.stikPrefs.data.map {
        LibraryConsent.fromWire(it[Keys.CONSENT])
    }

    val autoSaveFlow: Flow<Boolean> = context.stikPrefs.data.map {
        it[Keys.AUTO_SAVE] ?: true
    }

    val localeFlow: Flow<String> = context.stikPrefs.data.map {
        it[Keys.LOCALE] ?: ""
    }

    val updateCheckEnabledFlow: Flow<Boolean> = context.stikPrefs.data.map {
        it[Keys.UPDATE_CHECK_ENABLED] ?: false
    }

    suspend fun getConsent(): LibraryConsent = consentFlow.first()

    suspend fun setConsent(value: LibraryConsent) {
        context.stikPrefs.edit { it[Keys.CONSENT] = value.wire }
    }

    suspend fun isAutoSaveEnabled(): Boolean = autoSaveFlow.first()

    suspend fun setAutoSave(enabled: Boolean) {
        context.stikPrefs.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun setLocale(localeCode: String) {
        context.stikPrefs.edit { it[Keys.LOCALE] = localeCode }
    }

    suspend fun setUpdateCheckEnabled(enabled: Boolean) {
        context.stikPrefs.edit { it[Keys.UPDATE_CHECK_ENABLED] = enabled }
    }

    suspend fun readCachedUpdate(): Triple<Long, String?, String?> {
        val prefs = context.stikPrefs.data.first()
        return Triple(
            prefs[Keys.UPDATE_LAST_CHECK] ?: 0L,
            prefs[Keys.UPDATE_CACHED_VERSION],
            prefs[Keys.UPDATE_CACHED_URL],
        )
    }

    suspend fun writeCachedUpdate(checkedAtMs: Long, version: String?, url: String?) {
        context.stikPrefs.edit { prefs ->
            prefs[Keys.UPDATE_LAST_CHECK] = checkedAtMs
            if (version != null && url != null) {
                prefs[Keys.UPDATE_CACHED_VERSION] = version
                prefs[Keys.UPDATE_CACHED_URL] = url
            } else {
                prefs.remove(Keys.UPDATE_CACHED_VERSION)
                prefs.remove(Keys.UPDATE_CACHED_URL)
            }
        }
    }
}
