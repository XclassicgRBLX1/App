package com.mediagrab.downloader

import com.mediagrab.downloader.model.Platform
import com.mediagrab.downloader.network.LinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {

    @Test
    fun findsTikTokVideoLink() {
        val result = LinkParser.parse("https://www.tiktok.com/@user/video/7234567890123456789")
        assertEquals(1, result.links.size)
        assertEquals(Platform.TIKTOK, result.links[0].platform)
        assertNull(result.links[0].problem)
    }

    @Test
    fun findsShortTikTokLinkInsideText() {
        val result = LinkParser.parse("check this https://vm.tiktok.com/ZMabc123/ out")
        assertEquals(1, result.links.size)
        assertEquals("https://vm.tiktok.com/ZMabc123/", result.links[0].url)
        assertNull(result.links[0].problem)
    }

    @Test
    fun rejectsTikTokProfileAndSitePages() {
        assertNotNull(LinkParser.parse("https://www.tiktok.com/@user").links[0].problem)
        assertNotNull(LinkParser.parse("https://www.tiktok.com/tag/funny").links[0].problem)
        assertNotNull(LinkParser.parse("https://www.tiktok.com/discover").links[0].problem)
    }

    @Test
    fun findsPinterestPins() {
        val plain = LinkParser.parse("https://www.pinterest.com/pin/123456789/").links[0]
        assertEquals(Platform.PINTEREST, plain.platform)
        assertNull(plain.problem)

        val titled = LinkParser.parse("https://www.pinterest.com/pin/some-title--123456789/").links[0]
        assertNull(titled.problem)

        val regional = LinkParser.parse("https://pinterest.co.uk/pin/99887766/").links[0]
        assertEquals(Platform.PINTEREST, regional.platform)
        assertNull(regional.problem)

        val short = LinkParser.parse("https://pin.it/abc123").links[0]
        assertEquals(Platform.PINTEREST, short.platform)
        assertNull(short.problem)
    }

    @Test
    fun rejectsPinterestBoards() {
        val link = LinkParser.parse("https://www.pinterest.com/someuser/board/").links[0]
        assertNotNull(link.problem)
    }

    @Test
    fun ignoresOtherSitesAndEmailAddresses() {
        assertTrue(LinkParser.parse("https://example.com/video/1").links.isEmpty())
        assertTrue(LinkParser.parse("https://notpinterest.com/pin/123/").links.isEmpty())
        assertTrue(LinkParser.parse("a@tiktok.com").links.isEmpty())
    }

    @Test
    fun reportsUnsupportedLinks() {
        val result = LinkParser.parse("https://example.com/video/1")
        assertEquals(listOf("https://example.com/video/1"), result.unsupported)
    }

    @Test
    fun stripsTrailingPunctuation() {
        val result = LinkParser.parse("see (https://www.tiktok.com/@a/video/1234).")
        assertEquals("https://www.tiktok.com/@a/video/1234", result.links[0].url)
    }

    @Test
    fun addsSchemeToBareLinks() {
        val result = LinkParser.parse("tiktok.com/@a/video/555")
        assertEquals("https://tiktok.com/@a/video/555", result.links[0].url)
    }

    @Test
    fun findsSeveralMixedLinksAndRemovesDuplicates() {
        val text = """
            https://www.tiktok.com/@a/video/111
            https://www.pinterest.com/pin/222/
            https://www.tiktok.com/@a/video/111/
            https://tiktok.com/@a/video/111
        """.trimIndent()
        val result = LinkParser.parse(text)
        assertEquals(2, result.links.size)
        assertEquals(2, result.duplicatesRemoved)
        assertEquals(setOf(Platform.TIKTOK, Platform.PINTEREST), result.links.map { it.platform }.toSet())
    }

    @Test
    fun normalizeTreatsWwwAndTrailingSlashAsSame() {
        assertEquals(
            LinkParser.normalize("https://www.tiktok.com/@a/video/111/"),
            LinkParser.normalize("https://tiktok.com/@a/video/111"),
        )
    }
}
