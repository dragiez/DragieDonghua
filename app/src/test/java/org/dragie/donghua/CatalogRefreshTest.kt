package org.dragie.donghua

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup
import kotlinx.coroutines.runBlocking
import java.time.LocalDate

class CatalogRefreshTest {
    @Test
    fun timescapeContinuesWhenTheCalendarStopsAt52() {
        val page = Jsoup.parse("""
            <div class="eplister"><ul><li><a href="/beyond-the-timescape-episode-53-lucifer-donghua/">
            <div class="epl-num">53 [4K]</div><div class="epl-title">Beyond the Timescape Episode 53 English Sub</div>
            <div class="epl-date">December 19, 2026</div></a></li></ul></div>
        """, CatalogSource.ROOT)
        val current = dateEpisode(listedEpisodes(page, false).single(), "")
        val previous = episode("52").copy(airDate = "2026-12-12")
        val cached = current.copy(airDate = "")
        val merged = mergeEpisodes(listOf(cached, previous), listOf(current))
        val today = LocalDate.of(2026, 12, 19)
        assertEquals("53", merged.latestReleased(today)?.number)
        assertEquals(today, dateEpisode(cached, "").releaseDate)
        assertEquals("52", merged.latestReleased(today.minusDays(1))?.number)
        assertTrue(!dateEpisode(current.copy(title = "Episode 53 PV"), "").isReleased(today))
        assertTrue(!dateEpisode(current.copy(confirmedPreview = true), "").isReleased(today))
        assertTrue(!dateEpisode(current.copy(date = "unknown"), "").isReleased(today))
        assertTrue(!dateEpisode(current, "2026-12-26").isReleased(today))
    }

    @Test
    fun newestPlayerIsCheckedByNumberAndRecheckedWhenTheFullEpisodeArrives() = runBlocking {
        val today = LocalDate.of(2026, 12, 19)
        val listed = listOf("17", "18", "16").map { dateEpisode(episode(it), "") }
        val checked = mutableListOf<String>()
        val first = verifyLatest(listed, emptyList(), emptyMap(), false, today) {
            checked.add(it.number)
            if (it.number == "18") PlayerStatus.PREVIEW else PlayerStatus.FULL
        }
        assertEquals(listOf("18", "17"), checked)
        assertEquals("17", first.latestReleased(today)?.number)
        val next = verifyLatest(listed, first, emptyMap(), false, today) { PlayerStatus.FULL }
        assertEquals("18", next.latestReleased(today)?.number)
    }

    @Test
    fun aMissingCalendarDateRequiresAFullPlayerForNewReleases() = runBlocking {
        val latest = dateEpisode(episode("172"), "")
        val today = LocalDate.of(2026, 12, 19)
        val hidden = verifyLatest(listOf(latest), emptyList(), emptyMap(), false, today) { PlayerStatus.UNKNOWN }
        assertEquals(null, hidden.latestReleased(today))
        val verified = verifyLatest(listOf(latest), hidden, emptyMap(), false, today) { PlayerStatus.FULL }
        assertEquals("172", verified.latestReleased(today)?.number)
        assertEquals(verified, verifyLatest(listOf(latest), verified, emptyMap(), false, today) { PlayerStatus.UNKNOWN })
    }

    @Test
    fun upcomingEstimatesCannotBlockEarlyReleasesOrPromotePreviews() = runBlocking {
        val show = Series("custom", "custom", "Custom", "", null, "", "")
        val today = LocalDate.of(2026, 12, 19)
        val last = episode("9").copy(airDate = "2026-12-14")
        assertEquals(today.plusDays(2), upcomingDates(show, emptyMap(), listOf(last), today)[10])
        val posted = episode("10", date = "December 19, 2026")
        val early = dateEpisode(posted, "")
        val released = verifyLatest(listOf(early), emptyList(), emptyMap(), false, today) { PlayerStatus.FULL }
        assertEquals(today, released.latestReleased(today)?.releaseDate)
        val future = dateEpisode(posted, "2026-12-21")
        val pending = verifyLatest(listOf(future), emptyList(), emptyMap(), false, today) { error("Too early") }
        assertEquals(null, pending.latestReleased(today.plusDays(2)))
    }

    @Test
    fun timescapeSeasonNumbersContinueAcrossCalendarBoundaries() {
        val seasons = mapOf(1 to 26, 2 to 26, 3 to 24)
        assertEquals(52, continuousNumber(seasons, 2, 26))
        assertEquals(53, continuousNumber(seasons, 3, 1))
        assertEquals(77, continuousNumber(seasons, 4, 1))
    }

    @Test
    fun playerMetadataDistinguishesTheFullEpisodeFromAPreview() {
        fun player(duration: String, name: String = "BTT EP 53 ENGUSB + MULTI CC [4K]") =
            Jsoup.parse("""<div id="pembed"><meta itemprop="duration" content="$duration">
                <meta itemprop="name" content="$name"><meta itemprop="embedUrl" content="https://example.org/player"></div>""")
        assertEquals(PlayerStatus.FULL, playerStatus(player("P1023S")))
        assertEquals(PlayerStatus.PREVIEW, playerStatus(player("P63S")))
        assertEquals(PlayerStatus.PREVIEW, playerStatus(player("PT1M20S")))
        assertEquals(PlayerStatus.PREVIEW, playerStatus(player("PT3M", "Episode 54 Trailer")))
    }

    @Test
    fun renegadePostingDatesCannotPromoteNextWeeksPreviewToLatest() {
        val latest = Episode("168", "Episode 168",
            "https://luciferdonghua.org/renegade-immortal-xian-ni-episode-168-english-sub/", "November 16, 2026", airDate = "2026-11-22")
        val upcoming = latest.copy(number = "169", title = "Episode 169",
            url = latest.url.replace("168", "169"), date = "November 23, 2026", airDate = "2026-11-29")
        assertEquals(java.time.LocalDate.of(2026, 11, 22), latest.releaseDate)
        assertEquals(java.time.LocalDate.of(2026, 11, 29), upcoming.releaseDate)
        assertEquals(latest, listOf(upcoming, latest).latestReleased(java.time.LocalDate.of(2026, 11, 24)))
        assertTrue(!upcoming.isReleased(java.time.LocalDate.of(2026, 11, 24)))
    }

    @Test
    fun everyShowRequiresADatedFullEpisode() {
        val today = java.time.LocalDate.of(2026, 11, 24)
        for ((number, date) in listOf("168" to "2026-11-22", "49" to "2026-11-21",
            "13" to "2026-11-18", "219" to "2026-11-15")) {
            val full = episode(number).copy(airDate = date)
            assertTrue(full.isReleased(today))
            assertTrue(!full.copy(number = "$number PV").isReleased(today))
            assertTrue(!full.copy(confirmedPreview = true).isReleased(today.plusWeeks(1)))
            assertTrue(!full.copy(airDate = "2026-11-29").isReleased(today))
            assertTrue(!full.copy(airDate = "").isReleased(today))
        }
    }

    private fun episode(number: String, path: String = number, date: String = "November 23, 2026") =
        Episode(number, "Episode $number", "https://luciferdonghua.org/$path/", date)

    @Test
    fun liveEpisodesReplaceTheBuildSnapshotAndBecomeLatest() {
        val saved = listOf(episode("167"), episode("166"))
        val received = listOf(episode("169"), episode("168"), episode("167"))
        val merged = mergeEpisodes(saved, received)

        assertEquals(listOf("169", "168", "167", "166"), merged.map { it.number })
        assertTrue(merged.any { it.url == saved.last().url })
    }

    @Test
    fun staleOrPartialSourceCannotHideAlreadyDiscoveredEpisodes() {
        val saved = listOf(episode("169"), episode("168"), episode("167"))
        val stale = listOf(episode("167"), episode("166"))

        assertEquals(listOf("169", "168", "167", "166"),
            mergeEpisodes(saved, stale).map { it.number })
    }

    @Test
    fun refreshedMetadataReplacesPreviewAtTheSameUrl() {
        val preview = episode("220 pv", "episode-220", "November 21, 2026")
        val full = episode("220", "episode-220", "November 22, 2026")

        assertEquals(listOf(full), mergeEpisodes(listOf(preview), listOf(full, full)))
    }

    @Test
    fun insecureAndProtocolRelativeMirrorsAreUpgradedNotDropped() {
        assertEquals("https://ok.ru/videoembed/1?nochat=1", secureUrl("http://ok.ru/videoembed/1?nochat=1"))
        assertEquals("https://ok.ru/videoembed/1", secureUrl("//ok.ru/videoembed/1"))
        assertEquals("https://rumble.com/embed/v1/", secureUrl(" https://rumble.com/embed/v1/ "))
        assertEquals(null, secureUrl("javascript:alert(1)"))
        assertEquals(null, secureUrl(""))
    }

    @Test
    fun siteEpisodeNumbersDropQualityTagsAndLeadingZeros() {
        assertEquals("3", cleanNumber("03"))
        assertEquals("169", cleanNumber("169 [4K]"))
        assertEquals("1", cleanNumber("01 [4K]"))
        assertEquals("100", cleanNumber("100"))
        assertEquals("77 Battle of Gods", cleanNumber("77 [4K] Battle of Gods [PT-3]"))
        assertEquals("170 PV", cleanNumber("170 [PV]"))
        assertEquals("219 PV", cleanNumber("219 PV"))
    }

    @Test
    fun postingDatesAreReadForShowsMissingFromTheCalendar() {
        assertEquals("2026-11-29", postingDate("November 29, 2026"))
        assertEquals("2026-01-04", postingDate("January 4, 2026"))
        assertEquals("", postingDate("soon"))
    }

    @Test
    fun mixedNumberFormatsAndAlternateVersionsKeepNumericOrder() {
        val entries = listOf(
            episode("99"), episode("100"), episode("219 PV"),
            episode("209, 208"), episode("119", "119-4k"), episode("119")
        )
        val merged = mergeEpisodes(emptyList(), entries)

        assertEquals(listOf("219 PV", "209, 208", "119", "119", "100", "99"), merged.map { it.number })
        assertEquals(6, merged.map { it.url }.distinct().size)
        assertEquals(merged, mergeEpisodes(merged, entries))
    }
}
