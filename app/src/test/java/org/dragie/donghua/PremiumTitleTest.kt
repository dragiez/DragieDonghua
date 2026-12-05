package org.dragie.donghua

import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class PremiumTitleTest {
    private fun title(kind: String, vararg labels: String) = Jsoup.parse(
        "<div class='spe'><span><b>Type:</b> $kind</span></div><div class='eplister'><ul>" +
            labels.mapIndexed { index, label -> """
                <li><a href='/watch-$index/'><div class='epl-num'>$label</div>
                <div class='epl-title'>Title $label</div></a></li>
            """ }.joinToString("") + "</ul></div>", CatalogSource.ROOT)

    @Test fun publicTitleWithPremiumAdvertisingIsAllowed() = runBlocking {
        val page = title("Movie", "Full movie")
        page.body().append("<a href='/subscription/'>Go Premium</a><script>var P21 = {premium: '0'};</script>")
        val checked = mutableListOf<String>()
        requirePublicTitle(page) { url ->
            checked.add(url)
            Jsoup.parse("<div id='pembed'><iframe src='https://example.com/embed'></iframe></div>")
        }
        assertEquals(listOf("${CatalogSource.ROOT}/watch-0/"), checked)
    }

    @Test(expected = PremiumAccessRequired::class)
    fun movieWithPublicDetailsAndLockedWatchPageIsRejected() = runBlocking {
        requirePublicTitle(title("Movie", "Full movie")) { Jsoup.parse("<div id='luciferGate'>Premium members only</div>") }
    }

    @Test(expected = PremiumAccessRequired::class)
    fun seriesWithFreeTrailerAndPremiumEpisodeIsRejected() = runBlocking {
        requirePublicTitle(title("ONA", "TRAILER", "2", "1")) { url ->
            if (url.endsWith("watch-0/")) fail("A free trailer cannot establish full-episode access")
            Jsoup.parse("<div id='luciferGate'>Premium members only</div>")
        }
    }

    @Test(expected = PremiumAccessRequired::class)
    fun lockedMoviePartCannotBeMissedBehindOtherPublicParts() = runBlocking {
        requirePublicTitle(title("Movie", "PT-3", "PT-2", "PT-1")) { url ->
            Jsoup.parse(if (url.endsWith("watch-1/")) "<div id='luciferGate'></div>" else "<div id='pembed'></div>")
        }
    }

    @Test(expected = PremiumAccessRequired::class)
    fun titlePageGateIsRejectedBeforeFetchingWatchPages() = runBlocking {
        val page = title("ONA", "1")
        page.body().append("<div id='luciferGate'></div>")
        requirePublicTitle(page) { fail("Restricted title must stop here"); Jsoup.parse("") }
    }
}
