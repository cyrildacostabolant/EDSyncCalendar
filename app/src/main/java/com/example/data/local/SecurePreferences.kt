package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "edalerte_prefs")

data class StoredSession(
    val isLoggedIn: Boolean = false,
    val identifiant: String = "",
    val password: String = "",
    val token: String = "",
    val faCn: String = "",
    val faCv: String = "",
    val accountHolderName: String = "",
    val accountType: String = "",
    val selectedEleveId: Int = -1,
    val eleves: List<EleveProfile> = emptyList(),
    val hasCompletedInitialSync: Boolean = false
) {
    val selectedEleve: EleveProfile?
        get() = eleves.firstOrNull { it.id == selectedEleveId } ?: eleves.firstOrNull()
}

data class MonitoringSettings(
    val enabled: Boolean = true,
    val intervalMinutes: Long = 60L,
    val activeHoursOnly: Boolean = false,
    val pauseWeekends: Boolean = false,
    val lastCheckAt: Long = 0L,
    val lastSuccessAt: Long = 0L,
    val lastCheckStatus: String = "En attente de première vérification",
    val lastCheckError: String? = null,
    val totalChecksCount: Int = 0
)

class SecurePreferences(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val IDENTIFIANT = stringPreferencesKey("identifiant")
        val ENCRYPTED_PASSWORD = stringPreferencesKey("enc_password")
        val ENCRYPTED_TOKEN = stringPreferencesKey("enc_token")
        val ENCRYPTED_FA_CN = stringPreferencesKey("enc_fa_cn")
        val ENCRYPTED_FA_CV = stringPreferencesKey("enc_fa_cv")
        val ACCOUNT_HOLDER_NAME = stringPreferencesKey("account_holder_name")
        val ACCOUNT_TYPE = stringPreferencesKey("account_type")
        val SELECTED_ELEVE_ID = intPreferencesKey("selected_eleve_id")
        val ELEVES_JSON = stringPreferencesKey("eleves_json")
        val INITIAL_SYNC_ELEVE_IDS = stringPreferencesKey("initial_sync_eleve_ids")
        val LAST_SYNCED_MAX_DATES = stringPreferencesKey("last_synced_max_dates")

        val MONITORING_ENABLED = booleanPreferencesKey("monitoring_enabled")
        val INTERVAL_MINUTES = longPreferencesKey("interval_minutes")
        val ACTIVE_HOURS_ONLY = booleanPreferencesKey("active_hours_only")
        val PAUSE_WEEKENDS = booleanPreferencesKey("pause_weekends")
        val LAST_CHECK_AT = longPreferencesKey("last_check_at")
        val LAST_SUCCESS_AT = longPreferencesKey("last_success_at")
        val LAST_CHECK_STATUS = stringPreferencesKey("last_check_status")
        val LAST_CHECK_ERROR = stringPreferencesKey("last_check_error")
        val TOTAL_CHECKS_COUNT = intPreferencesKey("total_checks_count")
    }

    val sessionFlow: Flow<StoredSession> = context.dataStore.data.map { prefs ->
        val identifiant = prefs[Keys.IDENTIFIANT].orEmpty()
        val encPwd = prefs[Keys.ENCRYPTED_PASSWORD].orEmpty()
        val elevesJson = prefs[Keys.ELEVES_JSON].orEmpty()
        val eleves = if (elevesJson.isNotBlank()) {
            runCatching { json.decodeFromString<List<EleveProfile>>(elevesJson) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val selectedEleveId = prefs[Keys.SELECTED_ELEVE_ID] ?: (eleves.firstOrNull()?.id ?: -1)
        val syncedIds = prefs[Keys.INITIAL_SYNC_ELEVE_IDS].orEmpty()
            .split(",")
            .mapNotNull { it.toIntOrNull() }
            .toSet()

        StoredSession(
            isLoggedIn = identifiant.isNotBlank() && encPwd.isNotBlank() && eleves.isNotEmpty(),
            identifiant = identifiant,
            password = decrypt(encPwd),
            token = decrypt(prefs[Keys.ENCRYPTED_TOKEN].orEmpty()),
            faCn = decrypt(prefs[Keys.ENCRYPTED_FA_CN].orEmpty()),
            faCv = decrypt(prefs[Keys.ENCRYPTED_FA_CV].orEmpty()),
            accountHolderName = prefs[Keys.ACCOUNT_HOLDER_NAME].orEmpty(),
            accountType = prefs[Keys.ACCOUNT_TYPE].orEmpty(),
            selectedEleveId = selectedEleveId,
            eleves = eleves,
            hasCompletedInitialSync = selectedEleveId in syncedIds
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    val monitoringSettingsFlow: Flow<MonitoringSettings> = context.dataStore.data.map { prefs ->
        MonitoringSettings(
            enabled = prefs[Keys.MONITORING_ENABLED] ?: true,
            intervalMinutes = prefs[Keys.INTERVAL_MINUTES] ?: 60L,
            activeHoursOnly = prefs[Keys.ACTIVE_HOURS_ONLY] ?: false,
            pauseWeekends = prefs[Keys.PAUSE_WEEKENDS] ?: false,
            lastCheckAt = prefs[Keys.LAST_CHECK_AT] ?: 0L,
            lastSuccessAt = prefs[Keys.LAST_SUCCESS_AT] ?: 0L,
            lastCheckStatus = prefs[Keys.LAST_CHECK_STATUS]
                ?: "Surveillance prête — vérification toutes les heures",
            lastCheckError = prefs[Keys.LAST_CHECK_ERROR]?.takeIf { it.isNotBlank() },
            totalChecksCount = prefs[Keys.TOTAL_CHECKS_COUNT] ?: 0
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun getSession(): StoredSession = withContext(Dispatchers.IO) {
        sessionFlow.first()
    }

    suspend fun getMonitoringSettings(): MonitoringSettings = withContext(Dispatchers.IO) {
        monitoringSettingsFlow.first()
    }

    suspend fun saveLoginSession(
        identifiant: String,
        password: String,
        token: String,
        faCn: String,
        faCv: String,
        accountHolderName: String,
        accountType: String,
        eleves: List<EleveProfile>,
        selectedEleveId: Int
    ) = withContext(Dispatchers.IO) {
        val encPwd = encrypt(password)
        val encToken = encrypt(token)
        val encFaCn = if (faCn.isNotBlank() && faCv.isNotBlank()) encrypt(faCn) else null
        val encFaCv = if (faCn.isNotBlank() && faCv.isNotBlank()) encrypt(faCv) else null
        val encodedEleves = json.encodeToString(eleves)
        context.dataStore.edit { prefs ->
            prefs[Keys.IDENTIFIANT] = identifiant
            prefs[Keys.ENCRYPTED_PASSWORD] = encPwd
            prefs[Keys.ENCRYPTED_TOKEN] = encToken
            if (encFaCn != null && encFaCv != null) {
                prefs[Keys.ENCRYPTED_FA_CN] = encFaCn
                prefs[Keys.ENCRYPTED_FA_CV] = encFaCv
            }
            prefs[Keys.ACCOUNT_HOLDER_NAME] = accountHolderName
            prefs[Keys.ACCOUNT_TYPE] = accountType
            prefs[Keys.ELEVES_JSON] = encodedEleves
            prefs[Keys.SELECTED_ELEVE_ID] = selectedEleveId
        }
    }

    suspend fun updateToken(token: String) = withContext(Dispatchers.IO) {
        val encToken = encrypt(token)
        context.dataStore.edit { prefs ->
            prefs[Keys.ENCRYPTED_TOKEN] = encToken
        }
    }

    suspend fun saveFaDeviceToken(cn: String, cv: String) = withContext(Dispatchers.IO) {
        val encCn = encrypt(cn)
        val encCv = encrypt(cv)
        context.dataStore.edit { prefs ->
            prefs[Keys.ENCRYPTED_FA_CN] = encCn
            prefs[Keys.ENCRYPTED_FA_CV] = encCv
        }
    }

    suspend fun selectEleve(eleveId: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SELECTED_ELEVE_ID] = eleveId
        }
    }

    suspend fun markInitialSyncCompleted(eleveId: Int) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.INITIAL_SYNC_ELEVE_IDS].orEmpty()
                .split(",")
                .mapNotNull { it.toIntOrNull() }
                .toMutableSet()
            current.add(eleveId)
            prefs[Keys.INITIAL_SYNC_ELEVE_IDS] = current.joinToString(",")
        }
    }

    suspend fun getLastSyncedMaxDate(eleveId: Int): String? = withContext(Dispatchers.IO) {
        val prefs = context.dataStore.data.first()
        val map = parseMaxDates(prefs[Keys.LAST_SYNCED_MAX_DATES].orEmpty())
        map[eleveId]
    }

    suspend fun updateLastSyncedMaxDate(eleveId: Int, windowEnd: String) {
        context.dataStore.edit { prefs ->
            val map = parseMaxDates(prefs[Keys.LAST_SYNCED_MAX_DATES].orEmpty()).toMutableMap()
            val existing = map[eleveId]
            if (existing == null || windowEnd > existing) {
                map[eleveId] = windowEnd
                prefs[Keys.LAST_SYNCED_MAX_DATES] = map.entries.joinToString(",") { "${it.key}:${it.value}" }
            }
        }
    }

    private fun parseMaxDates(raw: String): Map<Int, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split(",").mapNotNull { entry ->
            val parts = entry.split(":")
            if (parts.size == 2) {
                val id = parts[0].toIntOrNull()
                val date = parts[1].trim()
                if (id != null && date.length == 10) id to date else null
            } else {
                null
            }
        }.toMap()
    }

    suspend fun updateMonitoringConfig(
        enabled: Boolean? = null,
        intervalMinutes: Long? = null,
        activeHoursOnly: Boolean? = null,
        pauseWeekends: Boolean? = null
    ) {
        context.dataStore.edit { prefs ->
            enabled?.let { prefs[Keys.MONITORING_ENABLED] = it }
            intervalMinutes?.let { prefs[Keys.INTERVAL_MINUTES] = it }
            activeHoursOnly?.let { prefs[Keys.ACTIVE_HOURS_ONLY] = it }
            pauseWeekends?.let { prefs[Keys.PAUSE_WEEKENDS] = it }
        }
    }

    suspend fun recordCheckResult(
        timestamp: Long,
        success: Boolean,
        statusMessage: String,
        errorMessage: String? = null
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_CHECK_AT] = timestamp
            if (success) {
                prefs[Keys.LAST_SUCCESS_AT] = timestamp
            }
            prefs[Keys.LAST_CHECK_STATUS] = statusMessage
            prefs[Keys.LAST_CHECK_ERROR] = errorMessage.orEmpty()
            prefs[Keys.TOTAL_CHECKS_COUNT] = (prefs[Keys.TOTAL_CHECKS_COUNT] ?: 0) + 1
        }
    }

    suspend fun clearSession() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.IDENTIFIANT)
            prefs.remove(Keys.ENCRYPTED_PASSWORD)
            prefs.remove(Keys.ENCRYPTED_TOKEN)
            prefs.remove(Keys.ENCRYPTED_FA_CN)
            prefs.remove(Keys.ENCRYPTED_FA_CV)
            prefs.remove(Keys.ACCOUNT_HOLDER_NAME)
            prefs.remove(Keys.ACCOUNT_TYPE)
            prefs.remove(Keys.SELECTED_ELEVE_ID)
            prefs.remove(Keys.ELEVES_JSON)
            prefs.remove(Keys.INITIAL_SYNC_ELEVE_IDS)
            prefs.remove(Keys.LAST_SYNCED_MAX_DATES)
            prefs.remove(Keys.LAST_CHECK_AT)
            prefs.remove(Keys.LAST_SUCCESS_AT)
            prefs.remove(Keys.LAST_CHECK_STATUS)
            prefs.remove(Keys.LAST_CHECK_ERROR)
            prefs.remove(Keys.TOTAL_CHECKS_COUNT)
        }
    }

    @Volatile
    private var cachedSecretKey: SecretKey? = null
    private val keyLock = Any()

    private fun getOrCreateSecretKey(): SecretKey? {
        cachedSecretKey?.let { return it }
        return synchronized(keyLock) {
            cachedSecretKey?.let { return@synchronized it }
            runCatching {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
                if (existingKey != null) {
                    cachedSecretKey = existingKey
                    return@runCatching existingKey
                }

                val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey().also { cachedSecretKey = it }
            }.getOrNull()
        }
    }

    private fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val key = getOrCreateSecretKey() ?: return plainText
        return runCatching {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$ENC_PREFIX$ivB64:$dataB64"
        }.getOrDefault(plainText)
    }

    private fun decrypt(storedValue: String): String {
        if (storedValue.isEmpty()) return ""
        if (!storedValue.startsWith(ENC_PREFIX)) return storedValue
        val key = getOrCreateSecretKey() ?: return ""
        return runCatching {
            val payload = storedValue.removePrefix(ENC_PREFIX)
            val parts = payload.split(":")
            if (parts.size != 2) return@runCatching ""
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "edalerte_cred_aes_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ENC_PREFIX = "enc_v1:"
    }
}
