package org.anibeaver.anibeaver.api

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.anibeaver.anibeaver.api.jsonStructures.AutofillMediaQuery
import org.anibeaver.anibeaver.api.jsonStructures.MediaQuery
import org.anibeaver.anibeaver.api.jsonStructures.PageQuery
import org.anibeaver.anibeaver.core.AutofillController
import org.anibeaver.anibeaver.core.ParsedAutofillData
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LegacyAniListLookupTest {
    @Test
    fun singleMediaLookupRejectsTheWrongType() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Wrong type"}}}}""",
    ) { api, _ ->
        var published = false
        assertFails {
            api.makeRequest(mapOf("mediaId" to "42", "type" to "MANGA"), ValueSetter<MediaQuery> { published = true })
        }
        assertFalse(published)
    }

    @Test
    fun mangaReleaseYearComesFromItsStartDate() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","seasonYear":null,"startDate":{"year":2019},"chapters":65}}}""",
    ) { api, requests ->
        val result = autofill(api, listOf("42"), forManga = true)
        assertEquals(2019, result.startYear)
        assertEquals(2019, result.endYear)
        assertEquals(65, result.eps_total)
        assertEquals(JsonPrimitive("MANGA"), requests.single().variables["type"])
        assertTrue("startDate" in requests.single().query)
    }

    @Test
    fun liveAiringFollowsUpcomingEvidenceRatherThanLatestReleaseYear() {
        val utcTomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val next = utcNoon(utcTomorrow)
        val following = utcNoon(utcTomorrow.plusWeeks(1))
        val afterBreak = utcNoon(utcTomorrow.plusWeeks(3))
        val stale = utcNoon(utcTomorrow.minusDays(5))
        val finishedFuture = utcNoon(utcTomorrow.plusDays(1))
        val finishedFollowing = utcNoon(utcTomorrow.plusDays(1).plusWeeks(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","startDate":{"year":2018},"status":"RELEASING",
                "nextAiringEpisode":{"airingAt":$next},"airingSchedule":{"nodes":[
                    {"airingAt":$following},{"airingAt":$stale},{"airingAt":$next},{"airingAt":$afterBreak}
                ]}}}}""",
            """{"data":{"Media":{"id":43,"type":"ANIME","seasonYear":2020,"status":"FINISHED",
                "airingSchedule":{"nodes":[{"airingAt":$finishedFuture},{"airingAt":$finishedFollowing}]}}}}""",
        ) { api, requests ->
            val result = autofill(api, listOf("42", "43"), forManga = false)
            assertEquals(weekday(utcTomorrow), result.airingScheduleWeekday)
            assertTrue(requests.all { "nextAiringEpisode" in it.query && "notYetAired: true" in it.query })
        }
    }

    @Test
    fun aWeeklyAiringPairCanHaveAnotherAiringBetweenIt() {
        val tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val first = tomorrow.atTime(10, 0).toEpochSecond(ZoneOffset.UTC)
        val between = utcNoon(tomorrow)
        val following = tomorrow.plusWeeks(1).atTime(10, 0).toEpochSecond(ZoneOffset.UTC)
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$first},
                "airingSchedule":{"nodes":[{"airingAt":$between},{"airingAt":$following}]}}}}""",
        ) { api, _ ->
            assertEquals(weekday(tomorrow), autofill(api, listOf("42"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun nonReleasingMediaDoesNotSupplyALiveWeekday() {
        val future = utcNoon(LocalDate.now(ZoneOffset.UTC).plusDays(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"FINISHED","airingSchedule":{"nodes":[{"airingAt":$future}]}}}}""",
            """{"data":{"Media":{"id":43,"type":"ANIME","status":"NOT_YET_RELEASED","airingSchedule":{"nodes":[{"airingAt":$future}]}}}}""",
            """{"data":{"Media":{"id":44,"type":"ANIME","airingSchedule":{"nodes":[{"airingAt":$future}]}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42", "43", "44"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun oldListingsDoNotSupplyALiveWeekdayEvenWhenMarkedReleasing() {
        val old = utcNoon(LocalDate.now(ZoneOffset.UTC).minusDays(7))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$old},
                "airingSchedule":{"nodes":[{"airingAt":$old}]}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun conflictingUpcomingWeekdaysStayUnknown() {
        val tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val next = utcNoon(tomorrow)
        val later = utcNoon(tomorrow.plusDays(1))
        val nextWeek = utcNoon(tomorrow.plusWeeks(1))
        val laterWeek = utcNoon(tomorrow.plusDays(1).plusWeeks(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","seasonYear":2018,"status":"RELEASING",
                "nextAiringEpisode":{"airingAt":$next},"airingSchedule":{"nodes":[{"airingAt":$nextWeek}]}}}}""",
            """{"data":{"Media":{"id":43,"type":"ANIME","seasonYear":2020,"status":"RELEASING",
                "airingSchedule":{"nodes":[{"airingAt":$later},{"airingAt":$laterWeek}]}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42", "43"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun duplicateUpcomingRowsDoNotEstablishAWeeklySchedule() {
        val upcoming = utcNoon(LocalDate.now(ZoneOffset.UTC).plusDays(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$upcoming},
                "airingSchedule":{"nodes":[{"airingAt":$upcoming},{"airingAt":$upcoming}]}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun twoUpcomingTimesOnTheSameWeekdayAreNotNecessarilyWeekly() {
        val tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val upcoming = utcNoon(tomorrow)
        val fortnight = utcNoon(tomorrow.plusWeeks(2))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$upcoming},
                "airingSchedule":{"nodes":[{"airingAt":$fortnight}]}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun upcomingRowsFromDifferentTitlesCannotFormAWeeklySchedule() {
        val tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val upcoming = utcNoon(tomorrow)
        val following = utcNoon(tomorrow.plusWeeks(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$upcoming}}}}""",
            """{"data":{"Media":{"id":43,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$following}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42", "43"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun aPastAiringCannotCompleteAWeeklySchedule() {
        val tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val upcoming = utcNoon(tomorrow)
        val past = utcNoon(tomorrow.minusWeeks(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$upcoming},
                "airingSchedule":{"nodes":[{"airingAt":$past}]}}}}""",
        ) { api, _ ->
            assertEquals(ReleaseSchedule.Irregular, autofill(api, listOf("42"), forManga = false).airingScheduleWeekday)
        }
    }

    @Test
    fun linkedReleaseYearRangePrefersKnownStartDatesAndFallsBackToSeasonYear() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","startDate":{"year":2018},"seasonYear":2019}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","startDate":{"year":0},"seasonYear":2021}}}""",
        """{"data":{"Media":{"id":44,"type":"ANIME","seasonYear":0}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43", "44"), forManga = false)
        assertEquals(2018, result.startYear)
        assertEquals(2021, result.endYear)
    }

    @Test
    fun anUpcomingAirDateIsNotEvidenceOfAReleaseStartYear() {
        val tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        val upcoming = utcNoon(tomorrow)
        val following = utcNoon(tomorrow.plusWeeks(1))
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","nextAiringEpisode":{"airingAt":$upcoming},
                "airingSchedule":{"nodes":[{"airingAt":$following}]},"seasonYear":-1}}}""",
        ) { api, _ ->
            val result = autofill(api, listOf("42"), forManga = false)
            assertEquals(0, result.startYear)
            assertEquals(0, result.endYear)
            assertEquals(weekday(tomorrow), result.airingScheduleWeekday)
        }
    }

    @Test
    fun unknownChapterCountDoesNotBecomeAPartialSeriesTotal() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","chapters":65}}}""",
        """{"data":{"Media":{"id":43,"type":"MANGA","chapters":null}}}""",
    ) { api, _ ->
        assertEquals(0, autofill(api, listOf("42", "43"), forManga = true).eps_total)
    }

    @Test
    fun unknownAnimeRuntimeInputsDoNotBecomeAPartialTotal() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"duration":24}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","episodes":5,"duration":null}}}""",
        """{"data":{"Media":{"id":42,"type":"ANIME","duration":24,"episodes":0}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","episodes":5,"duration":24}}}""",
    ) { api, _ ->
        repeat(2) {
            assertEquals(0, autofill(api, listOf("42", "43"), forManga = false).runtime)
        }
    }

    @Test
    fun unknownOrNonpositiveMangaVolumesDoNotBecomeAPartialTotal() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","volumes":12}}}""",
        """{"data":{"Media":{"id":43,"type":"MANGA","volumes":null}}}""",
        """{"data":{"Media":{"id":42,"type":"MANGA","volumes":12}}}""",
        """{"data":{"Media":{"id":43,"type":"MANGA","volumes":-1}}}""",
    ) { api, _ ->
        repeat(2) {
            assertEquals(0, autofill(api, listOf("42", "43"), forManga = true).runtime)
        }
    }

    @Test
    fun animeRuntimeIsBoundedBeforeMultiplicationOrAdditionCanWrap() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","episodes":65537,"duration":65537}}}""",
        """{"data":{"Media":{"id":42,"type":"ANIME","episodes":1,"duration":${Int.MAX_VALUE}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","episodes":1,"duration":1}}}""",
    ) { api, _ ->
        assertEquals(0, autofill(api, listOf("42"), forManga = false).runtime)
        assertEquals(0, autofill(api, listOf("42", "43"), forManga = false).runtime)
    }

    @Test
    fun mangaVolumeTotalIsBoundedBeforeAdditionCanWrap() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","volumes":${Int.MAX_VALUE}}}}""",
        """{"data":{"Media":{"id":43,"type":"MANGA","volumes":1}}}""",
    ) { api, _ ->
        assertEquals(0, autofill(api, listOf("42", "43"), forManga = true).runtime)
    }

    @Test
    fun knownPositiveRuntimeAndVolumeTotalsAreRetained() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"duration":24}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","episodes":1,"duration":90}}}""",
        """{"data":{"Media":{"id":42,"type":"MANGA","volumes":3}}}""",
        """{"data":{"Media":{"id":43,"type":"MANGA","volumes":5}}}""",
    ) { api, _ ->
        assertEquals(378, autofill(api, listOf("42", "43"), forManga = false).runtime)
        assertEquals(8, autofill(api, listOf("42", "43"), forManga = true).runtime)
    }

    @Test
    fun unavailableCommunityScoresDoNotDiluteAKnownScore() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","meanScore":92}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","meanScore":0}}}""",
        """{"data":{"Media":{"id":44,"type":"ANIME","meanScore":null}}}""",
    ) { api, _ ->
        assertEquals(92f, autofill(api, listOf("42", "43", "44"), forManga = false).avg_score)
    }

    @Test
    fun mangaArtCreditsDoNotIncludeAssistants() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","staff":{"edges":[
            {"role":"Story & Art","node":{"name":{"full":"Author"}}},
            {"role":"Art (Chapter 1)","node":{"name":{"full":"Artist"}}},
            {"role":"Art Assistant","node":{"name":{"full":"Assistant"}}}
        ]}}}}""",
    ) { api, _ ->
        assertEquals(listOf("Author", "Artist"), autofill(api, listOf("42"), forManga = true).author)
    }

    @Test
    fun aSingleMediaTitleIsNeverRewrittenAsASeasonLabel() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"The Four Seasons: Season2"}}}}""",
    ) { api, _ ->
        assertEquals("The Four Seasons: Season2", autofill(api, listOf("42"), forManga = false).name_en)
    }

    @Test
    fun groupedMediaTitlesRemoveCompactNumberedSeasonSuffixes() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Example Season1","romaji":"Rei: Season1"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{"english":"Example Season2","romaji":"Rei: Season 2"}}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Example", result.name_en)
        assertEquals("Rei", result.name_rm)
    }

    @Test
    fun numberedReleaseSuffixesConsumeTightAndSpacedDashDividers() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{
            "english":"Paper City—Season2","romaji":"Rei- Part 1","native":"Hoshi ‒ 1st Part"
        }}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{
            "english":"Paper City -Season 3","romaji":"Rei –Part 2","native":"Hoshi‑2nd Part"
        }}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Paper City", result.name_en)
        assertEquals("Rei", result.name_rm)
        assertEquals("Hoshi", result.name_jp)
    }

    @Test
    fun numberedReleaseSuffixesConsumeTheWholeDividerRun() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{
            "english":"Paper City——Season 2","romaji":"Rei : —Part 1","native":"Hoshi——After Dark"
        }}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{
            "english":"Paper City——Season 3","romaji":"Rei：– Part 2","native":"Hoshi——Before Dawn"
        }}}}""",
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Paper City——Season 2"}}}}""",
    ) { api, _ ->
        val grouped = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Paper City", grouped.name_en)
        assertEquals("Rei", grouped.name_rm)
        assertEquals("Hoshi——After Dark", grouped.name_jp)
        assertEquals("Paper City——Season 2", autofill(api, listOf("42"), forManga = false).name_en)
    }

    @Test
    fun releaseSuffixesAcceptUnicodeDividersAndWhitespaceInEachTitle() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{
            "english":"Paper City—\u00a0–SEASON2","romaji":"Hoshi:\u00a0—1st\u202fPart","native":"星の街\ud803\udeadPart2"
        }}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{
            "english":"Paper City\u202f− ：Part\u20033","romaji":"Hoshi\u3000—\u00a0–2nd\u0085Season","native":"星の街\u30003rd\u2003Season"
        }}}}""",
    ) { api, requests ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Paper City", result.name_en)
        assertEquals("Hoshi", result.name_rm)
        assertEquals("星の街", result.name_jp)
        assertEquals(listOf(JsonPrimitive(42), JsonPrimitive(43)), requests.map { it.variables["id"] })
    }

    @Test
    fun releaseSuffixesPreserveLongStemsAndHandleLongDividerRuns() {
        val stem = "空".repeat(16_384)
        val dividers = " —".repeat(16_384)
        val digits = "9".repeat(16_384)
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"${stem}${dividers}Season$digits"}}}}""",
            """{"data":{"Media":{"id":43,"type":"ANIME","title":{"english":"$stem: ${digits}th Part"}}}}""",
        ) { api, _ ->
            assertEquals(stem, autofill(api, listOf("42", "43"), forManga = false).name_en)
        }
    }

    @Test
    fun similarTitlesWithoutAnExactSuffixFallBackToTheFirstLinkedTitle() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{
            "english":"Paper City—Season 2 After Dark","romaji":"HoshiPart2","native":"星の街：2 Season"
        }}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{
            "english":"Paper City—Season 3 Before Dawn","romaji":"HoshiPart3","native":"星の街：3 Season"
        }}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Paper City—Season 2 After Dark", result.name_en)
        assertEquals("HoshiPart2", result.name_rm)
        assertEquals("星の街：2 Season", result.name_jp)
    }

    @Test
    fun unrelatedLinkedTitlesFallBackToAnActualTitleWithoutChangingPinnedArtwork() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Gatekeeper","romaji":"Hoshizora Dream"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{"english":"Gateway","romaji":"Hoshizora Dawn"},
            "coverImage":{"medium":"https://example.test/pinned.jpg"},"bannerImage":"https://example.test/banner.jpg"}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false, priorityIndex = 1)
        assertEquals("Gatekeeper", result.name_en)
        assertEquals("Hoshizora Dream", result.name_rm)
        assertEquals("https://example.test/pinned.jpg", result.cover_link)
        assertEquals("https://example.test/banner.jpg", result.banner_link)
    }

    @Test
    fun matchingReleaseSuffixesGroupAtAWholeTitleBoundary() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Example: Part 1","romaji":"Rei Season 2 Part 1","native":"Rei Season2"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{"english":"Example - 2nd Season","romaji":"Rei Season 2 Part 2"}}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Example", result.name_en)
        assertEquals("Rei Season 2", result.name_rm)
        assertEquals("Rei Season2", result.name_jp)
    }

    @Test
    fun anActualBaseTitleCanGroupWithAnExplicitSubtitle() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Paper City: After Dark","romaji":"Rei: Red Sky"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{"english":"Paper City","romaji":"Rei: Blue Sky"}}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Paper City", result.name_en)
        assertEquals("Rei: Red Sky", result.name_rm)
    }

    @Test
    fun genreSuggestionsTrimAndDeduplicateAcrossLinkedMedia() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","genres":[" Fantasy ","","  ","Drama"]}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","genres":["fantasy"," DRAMA ","Adventure"]}}}""",
    ) { api, _ ->
        assertEquals(listOf("Fantasy", "Drama", "Adventure"), autofill(api, listOf("42", "43"), forManga = false).genres)
    }

    @Test
    fun adultGenreIsNotOfferedAsAGenreOrCommunityTag() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","genres":["Action"," Hentai "]}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","genres":["hentai","Drama"],"tags":[
            {"name":" HENTAI ","rank":99}, {"name":"Found Family","rank":85}
        ]}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals(listOf("Action", "Drama"), result.genres)
        assertEquals(listOf("Found Family"), result.tags)
    }

    @Test
    fun tagSuggestionsExcludeFlaggedWeakAndDuplicateLabels() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","genres":[" Fantasy "],"tags":[
            {"name":"fantasy","rank":99}, {"name":"   ","rank":100}, {"name":"Low Rank","rank":69},
            {"name":"No Rank"}, {"name":"Plot Twist","rank":99,"isMediaSpoiler":true},
            {"name":"General Spoiler","rank":100,"isGeneralSpoiler":true}, {"name":"Adult","rank":100,"isAdult":true},
            {"name":" Time Travel ","rank":85}, {"name":"Mystery","rank":80}
        ]}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","tags":[
            {"name":"plot twist","rank":98,"isMediaSpoiler":false},
            {"name":"time travel","rank":76}, {"name":"Found Family","rank":70}
        ]}}}""",
        """{"data":{"Media":{"id":44,"type":"ANIME","tags":null}}}""",
    ) { api, requests ->
        assertEquals(listOf("Time Travel", "Mystery", "Found Family"), autofill(api, listOf("42", "43", "44"), forManga = false).tags)
        assertTrue(requests.all { request ->
            listOf("isMediaSpoiler", "isGeneralSpoiler", "isAdult").all { it in request.query }
        })
    }

    @Test
    fun numericAliasesAreFetchedOnceWithoutMovingThePreferredArt() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"coverImage":{"medium":"https://example.test/first.jpg"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","episodes":5,"coverImage":{"medium":"https://example.test/preferred.jpg"}}}}""",
    ) { api, requests ->
        val result = autofill(api, listOf("42", "042", "43"), forManga = false, priorityIndex = 2)
        assertEquals(listOf(JsonPrimitive(42), JsonPrimitive(43)), requests.map { it.variables["id"] })
        assertEquals(17, result.eps_total)
        assertEquals("https://example.test/preferred.jpg", result.cover_link)
    }

    @Test
    fun anAnimePreviewIsRejectedWhenAnyLinkReturnsManga() = withLookup(
        """{"data":{"Media":{"id":12,"type":"ANIME","episodes":12}}}""",
        """{"data":{"Media":{"id":42,"type":"MANGA","chapters":200}}}""",
    ) { api, requests ->
        var published = false
        var error: String? = null
        withAutofill(api) {
            AutofillController.pullParsedAutofill(listOf("12", "42"), { published = true }, this, onError = { error = it }, forManga = false)
        }
        assertFalse(published)
        assertEquals(listOf(JsonPrimitive("ANIME"), JsonPrimitive("ANIME")), requests.map { it.variables["type"] })
        assertTrue(error.orEmpty().contains("42"))
    }
    @Test
    fun pageAndPageSizeAreJsonIntegersButNumericSearchIsStillText() = withLookup(
        """{"data":{"Page":{"media":[]}}}"""
    ) { api, requests ->
        api.makeRequest(
            mapOf("page" to "1", "perPage" to "10", "search" to "86", "type" to "ANIME"),
            ValueSetter<PageQuery> {},
        )
        assertEquals(JsonPrimitive(1), requests.single().variables["page"])
        assertEquals(JsonPrimitive(10), requests.single().variables["perPage"])
        assertEquals(JsonPrimitive("86"), requests.single().variables["search"])
    }

    @Test
    fun autofillQueryConstrainsTheMediaTypeAndSendsAnIntegerId() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA"}}}"""
    ) { api, requests ->
        api.makeRequest(mapOf("id" to "42", "type" to "MANGA"), ValueSetter<AutofillMediaQuery> {})
        assertTrue("Media(id: \$id, type: \$type)" in requests.single().query)
        assertEquals(JsonPrimitive(42), requests.single().variables["id"])
        assertEquals(JsonPrimitive("MANGA"), requests.single().variables["type"])
    }

    @Test
    fun graphQlErrorsDoNotPublishPartialPublicResults() = withLookup(
        """{"data":{"Page":{"media":[]}},"errors":[{"message":"fixture error"}]}"""
    ) { api, _ ->
        var published = false
        assertFails {
            api.makeRequest(mapOf("search" to "Example", "type" to "ANIME"), ValueSetter<PageQuery> { published = true })
        }
        assertFalse(published)
    }
}

private fun utcNoon(date: LocalDate): Long = date.atTime(12, 0).toEpochSecond(ZoneOffset.UTC)

private fun weekday(date: LocalDate): ReleaseSchedule = ReleaseSchedule.entries[date.dayOfWeek.ordinal]

internal data class LookupRequest(val query: String, val variables: JsonObject)

internal suspend fun withAutofill(api: ApiHandler, test: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
    startKoin { modules(module { single { api } }) }
    try {
        coroutineScope(test)
    } finally {
        stopKoin()
    }
}

private suspend fun autofill(api: ApiHandler, ids: List<String>, forManga: Boolean, priorityIndex: Int? = null): ParsedAutofillData {
    var result: ParsedAutofillData? = null
    withAutofill(api) {
        AutofillController.pullParsedAutofill(ids, { result = it }, this, priorityIndex, { error(it) }, forManga)
    }
    return checkNotNull(result)
}

internal fun withLookup(
    vararg responses: String,
    test: suspend (ApiHandler, List<LookupRequest>) -> Unit,
) {
    val requests = java.util.concurrent.CopyOnWriteArrayList<LookupRequest>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/graphql") { exchange ->
        exchange.use {
            val json = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
            val index = requests.size
            requests += LookupRequest(json.getValue("query").let { (it as JsonPrimitive).content }, json.getValue("variables").jsonObject)
            val response = responses.getOrNull(index)
            val valid = exchange.requestMethod == "POST" && exchange.requestHeaders.getFirst("Authorization") == null && response != null
            val body = (response ?: "{}").encodeToByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (valid) 200 else 400, body.size.toLong())
            exchange.responseBody.write(body)
        }
    }
    val auth = object : ApiAuthorizationHandler(null) {
        override fun openUrl(url: String) = error("Public lookup tried to authorize")
    }
    auth.authCodeStorage.accessToken = "must-not-be-sent"
    val api = ApiHandler(auth, "http://127.0.0.1:${server.address.port}/graphql")
    server.start()
    try {
        runBlocking { test(api, requests) }
    } finally {
        api.client?.close()
        server.stop(0)
    }
}
