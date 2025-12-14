package com.example.x

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys

class CredentialsStore private constructor(private val prefs: SharedPreferences) {

    companion object {
        private const val TAG = "CredentialsStore"
        private const val PREF_FILE = "retrocam_credentials_v1"

        private const val KEY_EMAIL = "email"
        private const val KEY_PASSWORD = "password"
        private const val KEY_USERNAME = "username"
        private const val KEY_ACCEPTED_TERMS = "accepted_terms"
        private const val KEY_REMEMBERED = "remembered"

        private const val KEY_USED_EMAILS = "used_emails"
        private const val KEY_USED_USERNAMES = "used_usernames"
        private const val KEY_MIGRATION_DONE = "history_migration_done_v1"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_PROFILE_PICTURE = "profile_picture_url"

        @Volatile private var instance: CredentialsStore? = null

        fun getInstance(context: Context): CredentialsStore {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val prefs = createSecurePrefs(context.applicationContext)
                    CredentialsStore(prefs).also {
                        instance = it
                        it.migrateHistoryIfNeeded()
                    }
                }
            }
        }

        private fun createSecurePrefs(context: Context): SharedPreferences {
            return try {
                val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
                EncryptedSharedPreferences.create(
                    PREF_FILE,
                    masterKeyAlias,
                    context,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                Log.w(TAG, "Falling back to plain SharedPreferences: ${e.message}")
                context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            }
        }
    }

    // Current account
    fun saveEmailAndPassword(email: String, password: String) {
        prefs.edit().putString(KEY_EMAIL, email).putString(KEY_PASSWORD, password).apply()
    }
    fun saveUsername(username: String) { prefs.edit().putString(KEY_USERNAME, username).apply() }
    fun setAcceptedTerms(accepted: Boolean) { prefs.edit().putBoolean(KEY_ACCEPTED_TERMS, accepted).apply() }

    fun getEmail(): String? = prefs.getString(KEY_EMAIL, null)
    fun getPassword(): String? = prefs.getString(KEY_PASSWORD, null)
    fun getUsername(): String? = prefs.getString(KEY_USERNAME, null)
    fun isTermsAccepted(): Boolean = prefs.getBoolean(KEY_ACCEPTED_TERMS, false)

    fun setRemembered(remembered: Boolean) { prefs.edit().putBoolean(KEY_REMEMBERED, remembered).apply() }
    fun isRemembered(): Boolean = prefs.getBoolean(KEY_REMEMBERED, false)
    fun clearRememberFlag() { prefs.edit().remove(KEY_REMEMBERED).apply() }
    fun clearAll() { prefs.edit().clear().apply() }
    
    // Onboarding
    fun setOnboardingComplete(complete: Boolean) { prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, complete).apply() }
    fun isOnboardingComplete(): Boolean = prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)
    
    // Profile picture
    fun saveProfilePicture(url: String) { prefs.edit().putString(KEY_PROFILE_PICTURE, url).apply() }
    fun getProfilePicture(): String? = prefs.getString(KEY_PROFILE_PICTURE, null)

    // History snapshot
    fun getUsedEmails(): Set<String> =
        prefs.getStringSet(KEY_USED_EMAILS, emptySet())?.toSet() ?: emptySet()
    fun getUsedUsernames(): Set<String> =
        prefs.getStringSet(KEY_USED_USERNAMES, emptySet())?.toSet() ?: emptySet()

    // History add (force sync commit + logs)
    fun addUsedEmail(rawEmail: String) {
        val norm = normalizeEmail(rawEmail)
        val next = getUsedEmails().toMutableSet().apply { add(norm) }
        val ok = prefs.edit().putStringSet(KEY_USED_EMAILS, next).commit()
        Log.d(TAG, "addUsedEmail($norm) -> commit=$ok; now=${getUsedEmails()}")
    }
    fun addUsedUsername(rawUsername: String) {
        val norm = normalizeUsername(rawUsername)
        val next = getUsedUsernames().toMutableSet().apply { add(norm) }
        val ok = prefs.edit().putStringSet(KEY_USED_USERNAMES, next).commit()
        Log.d(TAG, "addUsedUsername($norm) -> commit=$ok; now=${getUsedUsernames()}")
    }

    // Availability checks (history-aware)
    fun isEmailTaken(rawEmail: String): Boolean {
        val norm = normalizeEmail(rawEmail)
        val taken = getUsedEmails().any { it == norm }
        Log.d(TAG, "isEmailTaken($norm) -> $taken; set=${getUsedEmails()}")
        return taken
    }
    fun isUsernameTaken(rawUsername: String): Boolean {
        val norm = normalizeUsername(rawUsername)
        val taken = getUsedUsernames().any { it == norm }
        Log.d(TAG, "isUsernameTaken($norm) -> $taken; set=${getUsedUsernames()}")
        return taken
    }

    // Normalization
    private fun normalizeEmail(email: String): String {
        val lower = email.trim().lowercase()
        val parts = lower.split("@")
        if (parts.size != 2) return lower
        val local = parts[0]
        val domain = parts[1]
        return if (domain == "gmail.com" || domain == "googlemail.com") {
            val normalizedLocal = local.substringBefore('+').replace(".", "")
            "$normalizedLocal@gmail.com"
        } else lower
    }
    private fun normalizeUsername(username: String): String = username.trim().lowercase()

    // One-time migration
    private fun migrateHistoryIfNeeded() {
        if (prefs.getBoolean(KEY_MIGRATION_DONE, false)) return
        val edits = prefs.edit()
        getEmail()?.let {
            val set = getUsedEmails().toMutableSet().apply { add(normalizeEmail(it)) }
            edits.putStringSet(KEY_USED_EMAILS, set)
        }
        getUsername()?.let {
            val set = getUsedUsernames().toMutableSet().apply { add(normalizeUsername(it)) }
            edits.putStringSet(KEY_USED_USERNAMES, set)
        }
        edits.putBoolean(KEY_MIGRATION_DONE, true).apply()
        Log.d(TAG, "Migration seeded used sets: emails=${getUsedEmails()} usernames=${getUsedUsernames()}")
    }
}
