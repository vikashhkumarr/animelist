package com.aperture.app.data.cloud

import androidx.annotation.Keep

@Keep
data class UserAccount(
    val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val photoUrl: String = "",
    val activeProfileId: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Keep
data class WatchProfile(
    val id: String = "",
    val userId: String = "",
    val name: String = "",
    val avatarData: String = "",
    val accentColorHex: String = "#E5E7EB",
    val hiddenCategories: List<String> = emptyList(),
    val kidsProfile: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Keep
data class CloudLibraryItem(
    val id: String = "",
    val userId: String = "",
    val profileId: String = "",
    val subjectId: String = "",
    val detailPath: String = "",
    val title: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val releaseYear: String = "",
    val rating: String = "",
    val categoryValue: Int = 0,
    val genresCsv: String = "",
    val inWatchlist: Boolean = false,
    val favorite: Boolean = false,
    val addedAtMs: Long = 0L,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Keep
data class CloudWatchProgress(
    val id: String = "",
    val userId: String = "",
    val profileId: String = "",
    val progressKey: String = "",
    val subjectId: String = "",
    val detailPath: String = "",
    val title: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val categoryValue: Int = 0,
    val season: Int = 0,
    val episode: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastWatchedAtMs: Long = 0L,
    val completed: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

object ProfileAccentColors {
    val palette: List<String> = listOf(
        "#F4F4F5",
        "#60A5FA",
        "#34D399",
        "#FBBF24",
        "#F472B6",
        "#A78BFA",
        "#FB7185",
        "#38BDF8",
    )
}

data class AccountSessionState(
    val signedIn: Boolean = false,
    val uid: String = "",
    val displayName: String = "",
    val email: String = "",
    val googlePhotoUrl: String = "",
    val account: UserAccount? = null,
    val profiles: List<WatchProfile> = emptyList(),
    val activeProfileId: String = "",
    val busy: Boolean = false,
    val syncing: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val activeProfile: WatchProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    val effectiveAvatar: String
        get() = activeProfile?.avatarData?.takeIf { it.isNotBlank() }
            ?: account?.photoUrl?.takeIf { it.isNotBlank() }
            ?: googlePhotoUrl

    val effectiveDisplayName: String
        get() = activeProfile?.name?.takeIf { it.isNotBlank() }
            ?: displayName.ifBlank { "Profile" }

    val effectiveAccentHex: String
        get() = activeProfile?.accentColorHex?.takeIf { it.isNotBlank() }
            ?: ProfileAccentColors.palette.first()
}
