package com.ultimatepro.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.ultimatepro.domain.model.Company
import com.ultimatepro.domain.model.CompanyRef
import com.ultimatepro.domain.model.User
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences>
    by preferencesDataStore(name = "ultimatecrm_session")

/** Who is signed in, and in which company. */
data class SessionPlace(
    val token: String, val userId: String, val email: String,
    val companyId: String, val companyName: String, val logoUrl: String?,
    val companies: List<CompanyRef>,
    val moreLocked: Boolean = false,
)

@Singleton
class TokenStore @Inject constructor(
    @ApplicationContext private val ctx: Context
) {
    companion object {
        val KEY_ACCESS  = stringPreferencesKey("access_token")
        val KEY_REFRESH = stringPreferencesKey("refresh_token")
        val KEY_USER    = stringPreferencesKey("user_json")
        val KEY_COMPANY = stringPreferencesKey("company_json")
        val KEY_ROLE    = stringPreferencesKey("user_role")
        val KEY_COMPANY_ID = stringPreferencesKey("company_id")
        val KEY_USER_ID = stringPreferencesKey("user_id")
        val KEY_PERMISSIONS = stringPreferencesKey("permissions_resolved")
        val KEY_COMPANIES = stringPreferencesKey("companies_json")
        val KEY_MORE_LOCKED = stringPreferencesKey("more_locked")
    }

    private val gson = Gson()
    /** One consistent picture of the session: the pass and the company it is for always match. */
    val place: Flow<SessionPlace?> = ctx.dataStore.data.map { p ->
        val token = p[KEY_ACCESS]?.takeIf { it.isNotBlank() } ?: return@map null
        val c = runCatching { gson.fromJson(p[KEY_COMPANY], Company::class.java) }.getOrNull()
        val list = runCatching { gson.fromJson<List<CompanyRef>>(p[KEY_COMPANIES], object : TypeToken<List<CompanyRef>>() {}.type) }.getOrNull()
        SessionPlace(token, p[KEY_USER_ID].orEmpty(), runCatching { gson.fromJson(p[KEY_USER], User::class.java)?.email }.getOrNull().orEmpty(),
            p[KEY_COMPANY_ID].orEmpty(), c?.name.orEmpty(), c?.logo_url, list.orEmpty(), p[KEY_MORE_LOCKED] == "1")
    }.distinctUntilChanged()

    /** What /auth/me says now: the company's name or logo may have changed, or a company was added or left. */
    suspend fun updateCompanies(forUserId: String, companyJson: String?, companiesJson: String?, moreLocked: Boolean = false) {
        ctx.dataStore.edit { p ->
            if (p[KEY_USER_ID] != forUserId) return@edit
            if (companyJson != null) p[KEY_COMPANY] = companyJson
            if (companiesJson != null) { p[KEY_COMPANIES] = companiesJson; p[KEY_MORE_LOCKED] = if (moreLocked) "1" else "" }
        }
    }

    suspend fun save(
        accessToken: String,
        refreshToken: String,
        userJson: String,
        companyJson: String,
        role: String,
        companyId: String,
        userId: String,
        permissionsJson: String = "{}",
        companiesJson: String = "[]",
        moreLocked: Boolean = false
    ) {
        ctx.dataStore.edit { p ->
            p[KEY_ACCESS]      = accessToken
            p[KEY_REFRESH]     = refreshToken
            p[KEY_USER]        = userJson
            p[KEY_COMPANY]     = companyJson
            p[KEY_ROLE]        = role
            p[KEY_COMPANY_ID]  = companyId
            p[KEY_USER_ID]     = userId
            p[KEY_PERMISSIONS] = permissionsJson
            p[KEY_COMPANIES]   = companiesJson
            p[KEY_MORE_LOCKED] = if (moreLocked) "1" else ""
        }
    }

    // P2.2 — refresh the access token (and rotated refresh token) in place, keeping the
    // rest of the session. Used by the 401 → refresh retry path.
    // Only for the session that asked ([oldRefresh]): the person may have switched company meanwhile.
    suspend fun updateTokens(oldRefresh: String, accessToken: String, refreshToken: String?): Boolean {
        var done = false
        ctx.dataStore.edit { p ->
            if (p[KEY_REFRESH] != oldRefresh) return@edit
            done = true
            p[KEY_ACCESS] = accessToken
            if (!refreshToken.isNullOrBlank()) p[KEY_REFRESH] = refreshToken
        }
        return done
    }

    suspend fun getAccessToken()  = ctx.dataStore.data.map { it[KEY_ACCESS]  }.first()
    suspend fun getRefreshToken() = ctx.dataStore.data.map { it[KEY_REFRESH] }.first()
    suspend fun getUserJson()     = ctx.dataStore.data.map { it[KEY_USER]    }.first()
    suspend fun getCompanyJson()  = ctx.dataStore.data.map { it[KEY_COMPANY] }.first()
    suspend fun getRole()         = ctx.dataStore.data.map { it[KEY_ROLE]    }.first()
    suspend fun getCompanyId()    = ctx.dataStore.data.map { it[KEY_COMPANY_ID] }.first()
    suspend fun getUserId()       = ctx.dataStore.data.map { it[KEY_USER_ID] }.first()
    suspend fun getPermissionsJson() = ctx.dataStore.data.map { it[KEY_PERMISSIONS] }.first()
    suspend fun isLoggedIn()      = getAccessToken()?.isNotBlank() == true

    suspend fun clear() {
        ctx.dataStore.edit { it.clear() }
    }
}
