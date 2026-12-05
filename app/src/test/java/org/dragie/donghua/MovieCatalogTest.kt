package org.dragie.donghua

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class MovieCatalogTest {
    private val today = LocalDate.of(2026, 12, 5)

    private fun page(vararg numbers: String) = Jsoup.parse(
        "<div class='spe'><span><b>Type:</b> Movie</span></div><div class='eplister'><ul>" +
            numbers.mapIndexed { i, number -> """
                <li><a href='/movie-part-$i/'><div class='epl-num'>$number</div>
                <div class='epl-title'>Film $number</div><div class='epl-date'>November 22, 2026</div></a></li>
            """ }.joinToString("") + "</ul></div>", CatalogSource.ROOT)

    @Test fun namedMoviePartsHaveDatesAndRemainInOrder() {
        val entries = movieReleaseDates(listedEpisodes(page("PT-03", "PT-02", "PT-01"), movie = true))
        assertEquals(listOf("Part 3", "Part 2", "Part 1"), entries.map { it.label })
        assertTrue(entries.all { it.isReleased(today) })
        assertEquals(LocalDate.of(2026, 11, 22), entries.first().releaseDate)
        assertEquals(entries, mergeEpisodes(emptyList(), entries))
        assertEquals(entries.first(), entries.latestReleased(today))
    }

    @Test fun fullMoviesArePlayableButTrailersAndFuturePartsAreHidden() {
        val entries = movieReleaseDates(listedEpisodes(page("Full movie", "TRAILER", "PT- 2"), movie = true))
        assertTrue(entries[0].isReleased(today))
        assertFalse(entries[1].isReleased(today))
        assertEquals("Part 2", entries[2].label)
        val future = entries[2].copy(date = "December 20, 2026")
        assertFalse(movieReleaseDates(listOf(future)).single().isReleased(today))
        assertFalse(movieReleaseDates(listOf(future.copy(date = "soon"))).single().isReleased(today))
    }

    @Test fun movieTypeComesFromMetadataAndLegacyCollectionsRecogniseMovieMarkers() {
        assertEquals(ContentType.MOVIE, pageContentType(page("Full movie")))
        assertEquals(ContentType.SERIES, pageContentType(Jsoup.parse("<div class='spe'><span><b>Type:</b> ONA</span></div>")))
        val old = Series("old", "two-emperors-movie", "Two Emperors", "Movie", 2026, "Action", "")
        assertTrue(old.isMovie)
        assertTrue(old.withType(ContentType.MOVIE).withArt(null, null).withTvmaze(null).isMovie)
        assertFalse(old.withType(ContentType.SERIES).isMovie)
    }

    @Test fun numericMoviePartsAreLabelledAsPartsAndSeriesStayEpisodes() {
        assertEquals("Part 1", listedEpisodes(page("02", "01"), movie = true).last().label)
        assertEquals("Full movie", listedEpisodes(page("01"), movie = true).single().label)
        assertEquals("Full movie", listedEpisodes(page("Movie"), movie = true).single().label)
        assertEquals("Episode 1", listedEpisodes(page("01"), movie = false).single().label)
        assertEquals("Full movie", listedEpisodes(page(""), movie = true).single().label)
    }
}
