package org.anibeaver.anibeaver.core.sync

internal data class AniListImportRow(
    val mediaId: Int,
    val title: String,
    val year: Int?,
    val total: Int?,
    val progress: Int?,
    val status: String?,
)
