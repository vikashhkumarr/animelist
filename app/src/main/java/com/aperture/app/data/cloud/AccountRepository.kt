package com.aperture.app.data.cloud

import android.content.Context
import android.util.Log
import com.aperture.app.data.local.LibraryItemEntity
import com.aperture.app.data.local.WatchProgressEntity
import com.aperture.app.data.preferences.HiddenCategoriesRepository
import com.aperture.app.data.preferences.ReadingProgressRepository
import com.aperture.app.data.repository.LibraryRepository
import com.aperture.app.data.repository.ProfileMutationEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Animelist account + sync, backed by Vikas's Cloudflare Worker + D1 API
 * (see AnimelistApiConfig.BASE_URL). Replaces the old Firebase Auth/Firestore
 * implementation; public interface and local per-profile partitions are the
 * same, so UI/ViewModels are unchanged apart from the email/password form.
 *
 * Login is compulsory (no guest mode): signed out, only the login gate is
 * reachable. Any pre-login data on the "local" partition is merged into the
 * account's active profile on first sign-in/restore (newer item wins) and
 * synced up; the local partition is cleared only after that sync succeeds.
 * Sync is full-state: GET /sync on sign-in/restore, PUT /sync after
 * profile/library/progress changes (debounced for mutation events).
 */
@Singleton
class AccountRepository @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val api: AnimelistApi,
    private val sessionStore: SessionStore,
    private val libraryRepository: LibraryRepository,
    private val hiddenCategoriesRepository: HiddenCategoriesRepository,
    private val readingProgressRepository: ReadingProgressRepository,
    private val activeProfileStore: ActiveProfileStore,
) {
    companion object {
        const val MAX_PROFILES = 6
        private const val TAG = "AccountRepository"
        internal val SAFE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,128}$")
    }

    private class RemoteProfile(
        var profile: WatchProfile,
        val library: MutableMap<String, JSONObject> = linkedMapOf(),
        val progress: MutableMap<String, JSONObject> = linkedMapOf(),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var pushJob: Job? = null

    private val _sessionState = MutableStateFlow(AccountSessionState())
    val sessionState: StateFlow<AccountSessionState> = _sessionState.asStateFlow()

    @Volatile
    private var session: StoredSession? = null

    @Volatile
    private var isDeletingAccount: Boolean = false

    // Last known server state; PUT /sync always sends this full state.
    private var remoteAccount: UserAccount? = null

    // Guard: never PUT before the first GET /sync of this session, otherwise an
    // empty local cache would wipe the server's full state.
    @Volatile
    private var remoteLoaded: Boolean = false
    private val remoteProfiles = linkedMapOf<String, RemoteProfile>()

    init {
        restoreSession()
        observeLocalProfileMutations()
        observeHiddenCategoryChanges()
    }

    // ---------- session restore ----------

    private fun restoreSession() {
        val stored = sessionStore.load() ?: return
        session = stored
        _sessionState.value = AccountSessionState(
            signedIn = true,
            uid = stored.uid,
            displayName = stored.displayName.ifBlank { "Animelist User" },
            email = stored.email,
        )
        scope.launch {
            try {
                val me = api.me(stored.token)
                val fresh = stored.copy(
                    email = me.optString("email").ifBlank { stored.email },
                    displayName = me.optString("displayName").ifBlank { stored.displayName },
                )
                session = fresh
                sessionStore.save(fresh)
                refreshFromServer()
                ensureDefaultProfile(fresh.displayName)
                val activeId = _sessionState.value.activeProfileId
                if (activeId.isNotBlank()) {
                    activeProfileStore.setCloudProfile(fresh.uid, activeId)
                    mergeLocalDataAndSync(fresh.uid, activeId)
                }
            } catch (e: AnimelistApiException) {
                if (e.status == 401) {
                    // Token expired/revoked: fall back to signed-out local mode.
                    session = null
                    sessionStore.clear()
                    remoteAccount = null
                    remoteProfiles.clear()
                    remoteLoaded = false
                    activeProfileStore.setLocal()
                    _sessionState.value = AccountSessionState(
                        statusMessage = "Session expired. Please sign in again.",
                    )
                } else {
                    Log.w(TAG, "Session restore check failed", e)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Session restore failed", e)
            }
        }
    }

    // ---------- local mutation observers ----------

    private fun observeLocalProfileMutations() {
        scope.launch {
            libraryRepository.mutationEvents.collect { event ->
                if (isDeletingAccount) return@collect
                val uid = session?.uid ?: return@collect
                val activeProfileId = _sessionState.value.activeProfileId
                if (activeProfileId.isBlank() || !SAFE_ID_REGEX.matches(activeProfileId)) {
                    return@collect
                }
                val eventKey = when (event) {
                    is ProfileMutationEvent.LibraryUpsert -> event.profileKey
                    is ProfileMutationEvent.LibraryDelete -> event.profileKey
                    is ProfileMutationEvent.ProgressUpsert -> event.profileKey
                    is ProfileMutationEvent.ProgressDelete -> event.profileKey
                    is ProfileMutationEvent.ProgressDeleteSubject -> event.profileKey
                    is ProfileMutationEvent.HistoryCleared -> event.profileKey
                }
                if (eventKey == ActiveProfileStore.cloudKey(uid, activeProfileId)) {
                    schedulePush(activeProfileId)
                }
            }
        }
    }

    private fun observeHiddenCategoryChanges() {
        scope.launch {
            hiddenCategoriesRepository.changes.collect { event ->
                if (isDeletingAccount) return@collect
                val uid = session?.uid ?: return@collect
                val activeProfileId = _sessionState.value.activeProfileId
                if (activeProfileId.isBlank() || !SAFE_ID_REGEX.matches(activeProfileId)) {
                    return@collect
                }
                if (event.profileKey == ActiveProfileStore.cloudKey(uid, activeProfileId)) {
                    val sanitized = event.hiddenTitles
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it.length <= 100 }
                        .distinctBy { HiddenCategoriesRepository.normalize(it) }
                        .take(HiddenCategoriesRepository.MAX_HIDDEN)
                    remoteProfiles[activeProfileId]?.let { remote ->
                        remote.profile = remote.profile.copy(hiddenCategories = sanitized)
                    }
                    _sessionState.update { current ->
                        current.copy(
                            profiles = current.profiles.map {
                                if (it.id == activeProfileId) it.copy(hiddenCategories = sanitized) else it
                            },
                        )
                    }
                    schedulePush(activeProfileId, rebuildFromLocal = false)
                }
            }
        }
    }

    /** Debounced full-state push after local changes. */
    private fun schedulePush(profileId: String, rebuildFromLocal: Boolean = true) {
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(1_000)
            val uid = session?.uid ?: return@launch
            runCatching {
                syncMutex.withLock {
                    if (rebuildFromLocal) rebuildProfileFromLocal(uid, profileId)
                    pushSyncLocked()
                }
            }.onFailure { Log.w(TAG, "Background sync push failed", it) }
        }
    }

    fun clearMessages() {
        _sessionState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    // ---------- auth ----------

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> =
        authenticate { api.login(email.trim(), password) }

    suspend fun registerWithEmail(
        email: String,
        password: String,
        displayName: String,
    ): Result<Unit> = authenticate {
        api.register(email.trim(), password, displayName.trim().take(80))
    }

    /** Generic response either way: never reveals whether the email exists. */
    suspend fun requestPasswordReset(email: String): Result<Unit> {
        _sessionState.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
        return try {
            val response = api.forgotPassword(email.trim())
            val message = response.optString("message").ifBlank {
                "If an account exists for that email, a password reset link has been sent."
            }
            _sessionState.update { it.copy(busy = false, statusMessage = message) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            val message = friendlyErrorMessage(e, "Could not send reset link. Please try again.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    /** One-time token from email/deep link. Success revokes all sessions. */
    suspend fun resetPasswordWithToken(token: String, newPassword: String): Result<Unit> {
        _sessionState.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
        return try {
            val response = api.resetPassword(token, newPassword)
            session = null
            sessionStore.clear()
            remoteLoaded = false
            remoteProfiles.clear()
            remoteAccount = null
            val message = response.optString("message").ifBlank {
                "Password updated. Sign in with your new password."
            }
            _sessionState.value = AccountSessionState(statusMessage = message)
            Result.success(Unit)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            val message = friendlyErrorMessage(e, "Reset failed. Request a new link and try again.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    private suspend fun authenticate(call: suspend () -> JSONObject): Result<Unit> {
        _sessionState.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
        return try {
            val response = call()
            val token = response.optString("token")
            val user = response.optJSONObject("user") ?: JSONObject()
            val uid = user.optString("id")
            if (token.isBlank() || uid.isBlank()) error("Sign-in failed. Please try again.")
            val stored = StoredSession(
                token = token,
                uid = uid,
                email = user.optString("email"),
                displayName = user.optString("displayName").ifBlank { "Animelist User" },
            )
            session = stored
            sessionStore.save(stored)
            // Pull first (guard: never push before GET /sync), merge any
            // pre-login local data, then open the gate. A sync failure does
            // not undo a successful sign-in; it is surfaced as a warning and
            // the next sync retries (local data is kept until sync succeeds).
            var syncWarning: String? = null
            try {
                refreshFromServer()
                ensureDefaultProfile(stored.displayName)
                val activeId = _sessionState.value.activeProfileId
                if (activeId.isNotBlank()) {
                    activeProfileStore.setCloudProfile(uid, activeId)
                    val syncResult = mergeLocalDataAndSync(uid, activeId)
                    if (syncResult.isFailure) {
                        syncWarning = syncResult.exceptionOrNull()?.message
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Initial sync after sign-in failed", e)
                syncWarning = friendlyErrorMessage(e, "Signed in, but sync failed. It will retry.")
            }
            _sessionState.update {
                it.copy(
                    signedIn = true,
                    uid = uid,
                    displayName = stored.displayName,
                    email = stored.email,
                    busy = false,
                    statusMessage = "Signed in as ${stored.displayName}",
                    errorMessage = syncWarning,
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Sign-in failed", e)
            val message = friendlyErrorMessage(e, "Sign-in failed. Please try again.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun signOut(activityContext: Context) {
        _sessionState.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
        withContext(NonCancellable) {
            pushJob?.cancel()
            session?.token?.let { token -> runCatching { api.logout(token) } }
            session = null
            sessionStore.clear()
            remoteAccount = null
            remoteProfiles.clear()
            remoteLoaded = false
            activeProfileStore.setLocal()
            _sessionState.value = AccountSessionState(statusMessage = "Signed out")
        }
    }

    /** Permanently deletes the Animelist account and all synced data. */
    suspend fun deleteAccount(activityContext: Context): Result<Unit> {
        if (isDeletingAccount) {
            return Result.failure(IllegalStateException("Account deletion is already in progress."))
        }
        val stored = session
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val profileIds = (remoteProfiles.keys + _sessionState.value.profiles.map { it.id } + "main")
            .distinct()
        isDeletingAccount = true
        _sessionState.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
        return try {
            api.deleteMe(stored.token)
            pushJob?.cancel()
            for (profileId in profileIds) {
                val key = ActiveProfileStore.cloudKey(stored.uid, profileId)
                libraryRepository.clearLocalDataForProfile(key)
                hiddenCategoriesRepository.clearForProfile(key)
                readingProgressRepository.clearForProfile(key)
            }
            session = null
            sessionStore.clear()
            remoteAccount = null
            remoteProfiles.clear()
            remoteLoaded = false
            activeProfileStore.setLocal()
            _sessionState.value = AccountSessionState(
                statusMessage = "Animelist account and synced data permanently deleted",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            val message = friendlyErrorMessage(e, "Failed to delete account. Please try again.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        } finally {
            isDeletingAccount = false
        }
    }

    // ---------- profiles ----------

    suspend fun createProfile(
        name: String,
        avatarData: String,
        accentColorHex: String,
        kidsProfile: Boolean,
    ): Result<WatchProfile> {
        val uid = session?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val cleanName = name.trim().take(30)
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Profile name is required"))
        if (_sessionState.value.profiles.size >= MAX_PROFILES) {
            return Result.failure(IllegalStateException("You can create up to $MAX_PROFILES profiles."))
        }
        val created = WatchProfile(
            id = "p_${UUID.randomUUID().toString().replace("-", "").take(16)}",
            userId = uid,
            name = cleanName,
            avatarData = sanitizeAvatarInput(avatarData),
            accentColorHex = accentColorHex.trim().take(16)
                .ifBlank { ProfileAccentColors.palette.first() },
            kidsProfile = kidsProfile,
            createdAtMs = System.currentTimeMillis(),
            updatedAtMs = System.currentTimeMillis(),
        )
        _sessionState.update { it.copy(busy = true, errorMessage = null) }
        return try {
            syncMutex.withLock {
                remoteProfiles[created.id] = RemoteProfile(created)
                remoteAccount = (remoteAccount ?: UserAccount(id = uid, userId = uid))
                    .copy(activeProfileId = created.id)
                pushSyncLocked()
            }
            activeProfileStore.setCloudProfile(uid, created.id)
            _sessionState.update { current ->
                current.copy(
                    busy = false,
                    profiles = current.profiles.filterNot { it.id == created.id } + created,
                    activeProfileId = created.id,
                    account = remoteAccount,
                    statusMessage = "Profile \"$cleanName\" created — fresh start ready",
                )
            }
            Result.success(created)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            remoteProfiles.remove(created.id)
            val message = friendlyErrorMessage(e, "Failed to create profile.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun updateProfile(
        profile: WatchProfile,
        name: String,
        avatarData: String,
        accentColorHex: String,
        kidsProfile: Boolean,
    ): Result<Unit> {
        session?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        if (profile.id.isBlank() || !SAFE_ID_REGEX.matches(profile.id)) {
            return Result.failure(IllegalArgumentException("Invalid profile ID"))
        }
        val cleanName = name.trim().take(30)
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Profile name is required"))
        val updated = profile.copy(
            name = cleanName,
            avatarData = sanitizeAvatarInput(avatarData),
            accentColorHex = accentColorHex.trim().take(16)
                .ifBlank { ProfileAccentColors.palette.first() },
            kidsProfile = kidsProfile,
            updatedAtMs = System.currentTimeMillis(),
        )
        _sessionState.update { it.copy(busy = true, errorMessage = null) }
        return try {
            syncMutex.withLock {
                val remote = remoteProfiles[profile.id] ?: RemoteProfile(updated)
                remote.profile = updated
                remoteProfiles[profile.id] = remote
                pushSyncLocked()
            }
            _sessionState.update { current ->
                current.copy(
                    busy = false,
                    profiles = current.profiles.map { if (it.id == profile.id) updated else it },
                    statusMessage = "Profile updated",
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            val message = friendlyErrorMessage(e, "Failed to update profile.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun deleteProfile(profileId: String): Result<Unit> {
        val uid = session?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val currentProfiles = _sessionState.value.profiles
        if (currentProfiles.size <= 1) {
            val message = "You must keep at least one watching profile."
            _sessionState.update { it.copy(errorMessage = message) }
            return Result.failure(IllegalStateException(message))
        }
        val remaining = currentProfiles.filterNot { it.id == profileId }
        val removed = remoteProfiles[profileId]
        _sessionState.update { it.copy(busy = true, errorMessage = null) }
        return try {
            val nextActiveId = if (_sessionState.value.activeProfileId == profileId) {
                remaining.first().id
            } else {
                _sessionState.value.activeProfileId
            }
            syncMutex.withLock {
                remoteProfiles.remove(profileId)
                remoteAccount = remoteAccount?.copy(activeProfileId = nextActiveId)
                pushSyncLocked()
            }
            // Note: PUT /sync only deletes library/progress rows inside profiles
            // it receives; the removed profile row itself is dropped from the
            // payload, and its local partition is cleared below.
            libraryRepository.clearLocalDataForProfile(ActiveProfileStore.cloudKey(uid, profileId))
            if (nextActiveId != profileId) activeProfileStore.setCloudProfile(uid, nextActiveId)
            _sessionState.update {
                it.copy(
                    busy = false,
                    profiles = remaining,
                    activeProfileId = nextActiveId,
                    account = remoteAccount,
                    statusMessage = "Profile deleted",
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            if (removed != null) remoteProfiles[profileId] = removed
            val message = friendlyErrorMessage(e, "Failed to delete profile.")
            _sessionState.update { it.copy(busy = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    suspend fun selectActiveProfile(profileId: String): Result<Unit> {
        val uid = session?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        if (profileId.isBlank() || !SAFE_ID_REGEX.matches(profileId)) {
            return Result.failure(IllegalArgumentException("Invalid profile ID"))
        }
        activeProfileStore.setCloudProfile(uid, profileId)
        _sessionState.update { it.copy(activeProfileId = profileId, errorMessage = null) }
        return try {
            syncMutex.withLock {
                remoteAccount = (remoteAccount ?: UserAccount(id = uid, userId = uid))
                    .copy(activeProfileId = profileId)
                pushSyncLocked()
            }
            syncProfile(uid, profileId)
            val name = _sessionState.value.profiles.firstOrNull { it.id == profileId }?.name
            _sessionState.update {
                it.copy(statusMessage = if (name != null) "Switched to $name" else "Profile switched")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = friendlyErrorMessage(e, "Failed to switch profile.")
            _sessionState.update { it.copy(errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    // ---------- sync ----------

    suspend fun syncNow(): Result<String> {
        val uid = session?.uid
        val profileId = _sessionState.value.activeProfileId.ifBlank {
            _sessionState.value.profiles.firstOrNull()?.id.orEmpty()
        }
        if (uid.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Sign in to sync your data."))
        }
        if (profileId.isBlank() || !SAFE_ID_REGEX.matches(profileId)) {
            return Result.failure(IllegalStateException("No active profile found."))
        }
        return try {
            refreshFromServer()
            syncProfile(uid, profileId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = friendlyErrorMessage(e, "Cloud sync failed.")
            _sessionState.update { it.copy(syncing = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    private suspend fun refreshFromServer() {
        val stored = session ?: return
        val payload = api.getSync(stored.token)
        syncMutex.withLock {
            applySyncPayloadLocked(stored.uid, payload)
            remoteLoaded = true
        }
    }

    private suspend fun ensureDefaultProfile(displayName: String) {
        val stored = session ?: return
        if (remoteProfiles.isNotEmpty()) return
        val firstName = displayName.substringBefore(' ').take(30).ifBlank { "Main" }
        val profile = WatchProfile(
            id = "main",
            userId = stored.uid,
            name = firstName,
            accentColorHex = ProfileAccentColors.palette.first(),
            createdAtMs = System.currentTimeMillis(),
            updatedAtMs = System.currentTimeMillis(),
        )
        syncMutex.withLock {
            if (remoteProfiles.isEmpty()) {
                remoteProfiles[profile.id] = RemoteProfile(profile)
                remoteAccount = (remoteAccount ?: UserAccount(
                    id = stored.uid,
                    userId = stored.uid,
                    displayName = displayName,
                )).copy(activeProfileId = profile.id)
                pushSyncLocked()
            }
        }
        _sessionState.update { current ->
            current.copy(
                profiles = listOf(profile),
                activeProfileId = profile.id,
                account = remoteAccount,
            )
        }
    }

    private fun applySyncPayloadLocked(uid: String, payload: JSONObject) {
        val accountJson = payload.optJSONObject("account") ?: JSONObject()
        val account = UserAccount(
            id = uid,
            userId = uid,
            displayName = accountJson.optString("displayName"),
            photoUrl = accountJson.optString("photoUrl"),
            activeProfileId = accountJson.optString("activeProfileId"),
        )
        remoteAccount = account
        remoteProfiles.clear()
        val profilesJson = payload.optJSONArray("profiles") ?: JSONArray()
        for (i in 0 until profilesJson.length()) {
            val entry = profilesJson.optJSONObject(i) ?: continue
            val profileId = entry.optString("profileId")
            if (profileId.isBlank() || !SAFE_ID_REGEX.matches(profileId)) continue
            val data = entry.optJSONObject("data") ?: JSONObject()
            val profile = WatchProfile(
                id = profileId,
                userId = uid,
                name = data.optString("name"),
                avatarData = data.optString("avatarData"),
                accentColorHex = data.optString("accentColorHex")
                    .ifBlank { ProfileAccentColors.palette.first() },
                hiddenCategories = data.optJSONArray("hiddenCategories").toStringList(),
                kidsProfile = data.optBoolean("kidsProfile"),
                createdAtMs = data.optLong("createdAtMs"),
                updatedAtMs = data.optLong("updatedAtMs"),
            )
            val remote = RemoteProfile(profile)
            entry.optJSONArray("library").forEachObject { item ->
                val docId = item.optString("docId")
                if (docId.isNotBlank()) remote.library[docId] = item.optJSONObject("data") ?: JSONObject()
            }
            entry.optJSONArray("progress").forEachObject { item ->
                val docId = item.optString("docId")
                if (docId.isNotBlank()) remote.progress[docId] = item.optJSONObject("data") ?: JSONObject()
            }
            remoteProfiles[profileId] = remote
            if (profile.hiddenCategories.isNotEmpty()) {
                scope.launch {
                    hiddenCategoriesRepository.replaceForProfile(
                        ActiveProfileStore.cloudKey(uid, profileId),
                        profile.hiddenCategories,
                    )
                }
            }
        }
        val profiles = remoteProfiles.values.map { it.profile }
            .sortedBy { if (it.createdAtMs > 0) it.createdAtMs else Long.MAX_VALUE }
        _sessionState.update { current ->
            val activeId = when {
                current.activeProfileId.isNotBlank() &&
                    profiles.any { it.id == current.activeProfileId } -> current.activeProfileId
                account.activeProfileId.isNotBlank() &&
                    profiles.any { it.id == account.activeProfileId } -> account.activeProfileId
                else -> profiles.firstOrNull()?.id.orEmpty()
            }
            current.copy(
                account = account,
                profiles = profiles,
                activeProfileId = activeId,
                displayName = account.displayName.ifBlank { current.displayName },
            )
        }
        val activeId = _sessionState.value.activeProfileId
        if (activeId.isNotBlank()) activeProfileStore.setCloudProfile(uid, activeId)
    }

    private fun buildSyncPayloadLocked(): JSONObject {
        val account = remoteAccount
        val accountJson = JSONObject()
            .put("displayName", account?.displayName ?: _sessionState.value.displayName)
            .put("photoUrl", account?.photoUrl.orEmpty())
            .put("activeProfileId", account?.activeProfileId
                ?: _sessionState.value.activeProfileId)
        val profilesJson = JSONArray()
        for ((profileId, remote) in remoteProfiles) {
            val profile = remote.profile
            val data = JSONObject()
                .put("name", profile.name)
                .put("avatarData", profile.avatarData)
                .put("accentColorHex", profile.accentColorHex)
                .put("hiddenCategories", JSONArray(profile.hiddenCategories))
                .put("kidsProfile", profile.kidsProfile)
                .put("createdAtMs", profile.createdAtMs)
                .put("updatedAtMs", profile.updatedAtMs)
            val libraryJson = JSONArray()
            remote.library.forEach { (docId, item) ->
                libraryJson.put(JSONObject().put("docId", docId).put("data", item))
            }
            val progressJson = JSONArray()
            remote.progress.forEach { (docId, item) ->
                progressJson.put(JSONObject().put("docId", docId).put("data", item))
            }
            profilesJson.put(
                JSONObject()
                    .put("profileId", profileId)
                    .put("data", data)
                    .put("library", libraryJson)
                    .put("progress", progressJson),
            )
        }
        return JSONObject().put("account", accountJson).put("profiles", profilesJson)
    }

    private suspend fun pushSyncLocked() {
        if (!remoteLoaded) throw IllegalStateException("Sync not loaded yet. Please try again.")
        val stored = session ?: throw IllegalStateException("Not signed in")
        api.putSync(stored.token, buildSyncPayloadLocked())
    }

    /**
     * Merge pre-login ("local" partition) library/progress/hidden categories
     * into the account's active profile, sync, and only then clear the local
     * partition so merged items are not resurrected on the next launch.
     * If sync fails the local data is kept untouched for a later retry.
     */
    private suspend fun mergeLocalDataAndSync(uid: String, profileId: String): Result<String> {
        mergeLocalPartitionInto(uid, profileId)
        val result = syncProfile(uid, profileId)
        if (result.isSuccess) {
            libraryRepository.clearLibraryAndProgressForProfile(
                ActiveProfileStore.LOCAL_PROFILE_KEY,
            )
            hiddenCategoriesRepository.clearForProfile(ActiveProfileStore.LOCAL_PROFILE_KEY)
            readingProgressRepository.clearForProfile(ActiveProfileStore.LOCAL_PROFILE_KEY)
        }
        return result
    }

    private suspend fun mergeLocalPartitionInto(uid: String, profileId: String) {
        val localKey = ActiveProfileStore.LOCAL_PROFILE_KEY
        val cloudKey = ActiveProfileStore.cloudKey(uid, profileId)
        // upsertCloud* keeps the newer item (addedAtMs / lastWatchedAtMs).
        libraryRepository.getAllLibraryItemsForProfile(localKey).forEach { item ->
            libraryRepository.upsertCloudLibraryItem(cloudKey, item)
        }
        libraryRepository.getAllWatchHistoryForProfile(localKey).forEach { item ->
            libraryRepository.upsertCloudProgress(cloudKey, item)
        }
        val localHidden = hiddenCategoriesRepository.getHiddenListForProfile(localKey)
        if (localHidden.isNotEmpty()) {
            val remote = remoteProfiles[profileId]
            val merged = ((remote?.profile?.hiddenCategories ?: emptyList()) + localHidden)
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.length <= 100 }
                .distinctBy { HiddenCategoriesRepository.normalize(it) }
                .take(HiddenCategoriesRepository.MAX_HIDDEN)
            if (remote != null) {
                remote.profile = remote.profile.copy(hiddenCategories = merged)
            }
            hiddenCategoriesRepository.replaceForProfile(cloudKey, merged)
            _sessionState.update { current ->
                current.copy(
                    profiles = current.profiles.map {
                        if (it.id == profileId) it.copy(hiddenCategories = merged) else it
                    },
                )
            }
        }
    }

    /** Merge local partition with cached remote state (newer timestamp wins), then push. */
    private suspend fun syncProfile(uid: String, profileId: String): Result<String> {
        val localProfileKey = ActiveProfileStore.cloudKey(uid, profileId)
        _sessionState.update { it.copy(syncing = true, errorMessage = null) }
        return try {
            var libraryCount = 0
            var progressCount = 0
            syncMutex.withLock {
                val remote = remoteProfiles[profileId]
                    ?: RemoteProfile(WatchProfile(id = profileId, userId = uid))
                        .also { remoteProfiles[profileId] = it }

                val localLibrary = libraryRepository.getAllLibraryItemsForProfile(localProfileKey)
                    .associateBy { toSafeDocId(it.subjectId) }
                for ((docId, data) in remote.library) {
                    val remoteItem = data.toLibraryEntity(docId, localProfileKey) ?: continue
                    val local = localLibrary[docId]
                    if (local == null || remoteItem.addedAtMs >= local.addedAtMs) {
                        if (remoteItem.inWatchlist || remoteItem.isFavorite) {
                            libraryRepository.upsertCloudLibraryItem(localProfileKey, remoteItem)
                            libraryCount++
                        }
                    }
                }

                val localProgress = libraryRepository.getAllWatchHistoryForProfile(localProfileKey)
                    .associateBy { toSafeDocId(it.key) }
                for ((docId, data) in remote.progress) {
                    val remoteItem = data.toProgressEntity(docId, localProfileKey) ?: continue
                    val local = localProgress[docId]
                    if (local == null || remoteItem.lastWatchedAtMs >= local.lastWatchedAtMs) {
                        libraryRepository.upsertCloudProgress(localProfileKey, remoteItem)
                        progressCount++
                    }
                }

                rebuildProfileFromLocal(uid, profileId)
                libraryCount = maxOf(libraryCount, remote.library.size)
                progressCount = maxOf(progressCount, remote.progress.size)
                pushSyncLocked()
            }
            val summary = "Synced • $libraryCount saved, $progressCount watched"
            _sessionState.update { it.copy(syncing = false, statusMessage = summary, errorMessage = null) }
            Result.success(summary)
        } catch (e: CancellationException) {
            _sessionState.update { it.copy(syncing = false) }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed", e)
            val message = friendlyErrorMessage(e, "Cloud sync failed.")
            _sessionState.update { it.copy(syncing = false, errorMessage = message) }
            Result.failure(IllegalStateException(message, e))
        }
    }

    private suspend fun rebuildProfileFromLocal(uid: String, profileId: String) {
        val remote = remoteProfiles[profileId] ?: return
        val localProfileKey = ActiveProfileStore.cloudKey(uid, profileId)
        remote.library.clear()
        libraryRepository.getAllLibraryItemsForProfile(localProfileKey).forEach { item ->
            remote.library[toSafeDocId(item.subjectId)] = item.toJson(uid, profileId)
        }
        remote.progress.clear()
        libraryRepository.getAllWatchHistoryForProfile(localProfileKey).forEach { item ->
            remote.progress[toSafeDocId(item.key)] = item.toJson(uid, profileId)
        }
    }

    // ---------- JSON mapping (same field names as the old Firestore docs) ----------

    private fun LibraryItemEntity.toJson(uid: String, profileId: String): JSONObject = JSONObject()
        .put("userId", uid)
        .put("profileId", profileId)
        .put("subjectId", subjectId.take(128))
        .put("detailPath", detailPath.take(300))
        .put("title", title.trim().take(200).ifBlank { "Untitled" })
        .put("posterUrl", posterUrl.take(1000))
        .put("backdropUrl", backdropUrl.take(1000))
        .put("releaseYear", releaseYear.take(20))
        .put("rating", rating.take(20))
        .put("categoryValue", categoryValue.coerceIn(0, 100))
        .put("genresCsv", genresCsv.take(500))
        .put("inWatchlist", inWatchlist)
        .put("favorite", isFavorite)
        .put("addedAtMs", addedAtMs.coerceAtLeast(0L))

    private fun WatchProgressEntity.toJson(uid: String, profileId: String): JSONObject = JSONObject()
        .put("userId", uid)
        .put("profileId", profileId)
        .put("progressKey", key.take(160))
        .put("subjectId", subjectId.take(128))
        .put("detailPath", detailPath.take(300))
        .put("title", title.trim().take(200).ifBlank { "Untitled" })
        .put("posterUrl", posterUrl.take(1000))
        .put("backdropUrl", backdropUrl.take(1000))
        .put("categoryValue", categoryValue.coerceIn(0, 100))
        .put("season", season.coerceIn(0, 500))
        .put("episode", episode.coerceIn(0, 5000))
        .put("positionMs", positionMs.coerceAtLeast(0L))
        .put("durationMs", durationMs.coerceAtLeast(0L))
        .put("lastWatchedAtMs", lastWatchedAtMs.coerceAtLeast(0L))
        .put("completed", completed)

    private fun JSONObject.toLibraryEntity(docId: String, localProfileKey: String): LibraryItemEntity? {
        val subjectId = optString("subjectId")
        if (subjectId.isBlank()) return null
        return LibraryItemEntity(
            subjectId = subjectId,
            detailPath = optString("detailPath"),
            title = optString("title"),
            posterUrl = optString("posterUrl"),
            backdropUrl = optString("backdropUrl"),
            releaseYear = optString("releaseYear"),
            rating = optString("rating"),
            categoryValue = optInt("categoryValue"),
            genresCsv = optString("genresCsv"),
            inWatchlist = optBoolean("inWatchlist"),
            isFavorite = optBoolean("favorite"),
            addedAtMs = optLong("addedAtMs"),
            profileId = localProfileKey,
        )
    }

    private fun JSONObject.toProgressEntity(docId: String, localProfileKey: String): WatchProgressEntity? {
        val progressKey = optString("progressKey")
        val subjectId = optString("subjectId")
        if (progressKey.isBlank() || subjectId.isBlank()) return null
        return WatchProgressEntity(
            key = progressKey,
            subjectId = subjectId,
            detailPath = optString("detailPath"),
            title = optString("title"),
            posterUrl = optString("posterUrl"),
            backdropUrl = optString("backdropUrl"),
            categoryValue = optInt("categoryValue"),
            season = optInt("season"),
            episode = optInt("episode"),
            positionMs = optLong("positionMs"),
            durationMs = optLong("durationMs"),
            lastWatchedAtMs = optLong("lastWatchedAtMs"),
            completed = optBoolean("completed"),
            profileId = localProfileKey,
        )
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
    }

    private fun JSONArray?.forEachObject(block: (JSONObject) -> Unit) {
        if (this == null) return
        for (i in 0 until length()) optJSONObject(i)?.let(block)
    }

    // ---------- helpers ----------

    private fun friendlyErrorMessage(e: Exception, fallback: String): String =
        e.localizedMessage?.takeIf { it.isNotBlank() } ?: fallback

    private fun sanitizeAvatarInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length <= 120_000 &&
            (trimmed.startsWith("https://") || AvatarImageHelper.isBase64DataUri(trimmed))
        ) {
            return trimmed
        }
        return ""
    }

    private fun toSafeDocId(raw: String): String {
        val trimmed = raw.trim()
        if (SAFE_ID_REGEX.matches(trimmed)) return trimmed
        val normalized = trimmed.replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_')
        val hash = sha256Short(trimmed)
        val prefix = normalized.take(110).ifBlank { "item" }
        return "${prefix}_$hash".take(128)
    }

    private fun sha256Short(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.take(6).joinToString("") { "%02x".format(it) }
    }
}
