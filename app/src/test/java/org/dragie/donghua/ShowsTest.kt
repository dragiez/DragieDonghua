package org.dragie.donghua

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ShowsTest {
    @Test
    fun splitsSiteTitles() {
        assertEquals(ShowTitle("Martial Universe", "Wu Dong Qian Kun", 7, null),
            parseShowTitle("Martial Universe [Wu Dong Qian Kun] Season 7"))
        assertEquals(ShowTitle("Perfect World", "Wanmei Shijie", null, null),
            parseShowTitle("Perfect World [Wanmei Shijie]"))
        assertEquals(ShowTitle("Beyond the Timescape", "", null, 2025),
            parseShowTitle("Beyond the Timescape (2025)"))
        assertEquals(ShowTitle("Swallowed Star", "Tunshi Xingkong", null, null),
            parseShowTitle("Swallowed Star (Tunshi Xingkong)"))
        assertEquals(ShowTitle("Xian Ni", "", null, null), parseShowTitle("[Xian Ni]"))
    }

    @Test
    fun anchorsSiteNumberingToClosestAirDate() {
        val start = LocalDate.of(2026, 9, 3)
        // TVmaze restarts at 1 for season 2, while the site counts on from 26.
        val tv = (1..26).map { TvEpisode(1, it, start.minusWeeks(40L - it)) } +
            (1..10).map { TvEpisode(2, it, start.plusWeeks(it - 1L)) }
        // The site posted episode 30 a day after season 2 episode 4 aired.
        val dates = alignReleaseDates(tv, 30 to start.plusWeeks(3).plusDays(1), season = 2)
        assertEquals(start.plusWeeks(3), dates[30])
        assertEquals(start.plusWeeks(4), dates[31])
        assertEquals(start.plusWeeks(9), dates[36])
        assertNull(dates[37])
    }

    @Test
    fun fallsBackToSeasonNumbersWithoutAnchor() {
        val tv = listOf(TvEpisode(6, 1, LocalDate.of(2025, 1, 1)), TvEpisode(7, 1, LocalDate.of(2026, 11, 29)),
            TvEpisode(7, 2, LocalDate.of(2026, 12, 6)), TvEpisode(7, 3, null))
        assertEquals(mapOf(1 to LocalDate.of(2026, 11, 29), 2 to LocalDate.of(2026, 12, 6)),
            alignReleaseDates(tv, null, season = 7))
    }

    @Test
    fun splitsLongTitlesForBanner() {
        val show = Series("site-x", "x", "Throne of Seal", "", null, "", "")
        assertEquals("THRONE OF\nSEAL", show.bannerTitle)
    }
}
