package org.dragie.donghua

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogRefreshTest {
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
