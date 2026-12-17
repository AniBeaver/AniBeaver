package org.anibeaver.anibeaver.core.datastructures

internal data class AutofillResultSelection(
    val name: String?,
    val year: Int?,
    val studios: List<String>,
    val author: List<String>,
    val genres: List<String>,
    val cover: String?,
    val banner: String?,
    val airingSchedule: ReleaseSchedule?,
    val episodes: Int?,
    val partTotals: Set<LinkedPartTotal> = emptySet(),
)