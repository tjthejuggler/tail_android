package com.example.tail

import com.example.tail.data.LinkKind
import com.example.tail.data.LinkPreviewStore
import com.example.tail.data.YOUTUBE_PACKAGE
import com.example.tail.data.decodeLinkAssociations
import com.example.tail.data.encodeLinkAssociations
import com.example.tail.data.linkFallbackLabels
import com.example.tail.data.parseHabitLink
import com.example.tail.data.splitPastedLinks
import com.example.tail.data.youtubeOEmbedUrl
import com.example.tail.data.youtubeThumbnailUrl
import com.example.tail.data.youtubeVideoId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the habit link-association helpers (see HabitLinks.kt):
 * YouTube video-id parsing across URL shapes, link classification, paste
 * parsing, the preview parser and the persistence codec.
 */
class HabitLinksTest {

    private val ID = "dQw4w9WgXcQ"

    // ── YouTube video id ───────────────────────────────────────────────────

    @Test
    fun `video id is parsed from every youtube url shape`() {
        assertEquals(ID, youtubeVideoId("https://www.youtube.com/watch?v=$ID"))
        assertEquals(ID, youtubeVideoId("https://youtube.com/watch?v=$ID&t=42s"))
        assertEquals(ID, youtubeVideoId("https://m.youtube.com/watch?v=$ID&list=PL1&index=2"))
        assertEquals(ID, youtubeVideoId("https://music.youtube.com/watch?v=$ID"))
        assertEquals(ID, youtubeVideoId("https://youtu.be/$ID"))
        assertEquals(ID, youtubeVideoId("https://youtu.be/$ID?t=10"))
        assertEquals(ID, youtubeVideoId("https://www.youtube.com/shorts/$ID"))
        assertEquals(ID, youtubeVideoId("https://www.youtube.com/live/$ID"))
        assertEquals(ID, youtubeVideoId("https://www.youtube.com/embed/$ID?start=5"))
        assertEquals(ID, youtubeVideoId("https://www.youtube-nocookie.com/embed/$ID"))
        // Un-normalized input is tolerated
        assertEquals(ID, youtubeVideoId("  youtu.be/$ID  "))
    }

    @Test
    fun `non video youtube pages and foreign sites have no video id`() {
        assertNull(youtubeVideoId("https://www.youtube.com/playlist?list=PL1234567890"))
        assertNull(youtubeVideoId("https://www.youtube.com/@somechannel"))
        assertNull(youtubeVideoId("https://example.com/watch?v=$ID"))
        // Ids must be exactly 11 characters
        assertNull(youtubeVideoId("https://youtu.be/short"))
        assertNull(youtubeVideoId("https://www.youtube.com/watch?v="))
        assertNull(youtubeVideoId(""))
    }

    // ── Classification ─────────────────────────────────────────────────────

    @Test
    fun `youtube video link carries thumbnail and preferred app`() {
        val link = parseHabitLink("youtu.be/$ID")
        assertTrue(link.isYouTubeVideo)
        assertEquals(LinkKind.YOUTUBE_VIDEO, link.kind)
        assertEquals(ID, link.videoId)
        assertEquals("youtu.be", link.host)
        assertEquals("https://i.ytimg.com/vi/$ID/mqdefault.jpg", link.thumbnailUrl)
        assertEquals(YOUTUBE_PACKAGE, link.preferredApp)
        // Stored form is the normalized URI
        assertEquals("https://youtu.be/$ID", link.url)
    }

    @Test
    fun `youtube playlist opens in youtube but has no thumbnail`() {
        val link = parseHabitLink("https://www.youtube.com/playlist?list=PL123")
        assertEquals(LinkKind.YOUTUBE_OTHER, link.kind)
        assertNull(link.videoId)
        assertNull(link.thumbnailUrl)
        assertEquals(YOUTUBE_PACKAGE, link.preferredApp)
    }

    @Test
    fun `plain links and deep links are generic and use the default handler`() {
        val page = parseHabitLink("en.wikipedia.org/wiki/Habit")
        assertEquals(LinkKind.GENERIC, page.kind)
        assertEquals("https://en.wikipedia.org/wiki/Habit", page.url)
        assertEquals("en.wikipedia.org", page.host)
        assertNull(page.preferredApp)

        val deep = parseHabitLink("obsidian://open?vault=My Vault")
        assertEquals(LinkKind.GENERIC, deep.kind)
        assertEquals("obsidian://open?vault=My%20Vault", deep.url)
        assertEquals("open", deep.host)
        assertNull(deep.preferredApp)

        // Scheme-only URIs fall back to the scheme as the display host
        assertEquals("tel", parseHabitLink("tel:+393331234567").host)
    }

    @Test
    fun `fallback labels describe videos and web pages`() {
        assertEquals("YouTube video" to "youtube.com", linkFallbackLabels(parseHabitLink("youtu.be/$ID")))
        assertEquals(
            "en.wikipedia.org" to "/wiki/Habit",
            linkFallbackLabels(parseHabitLink("https://en.wikipedia.org/wiki/Habit"))
        )
        assertEquals(
            "example.com" to "https://example.com",
            linkFallbackLabels(parseHabitLink("https://example.com"))
        )
    }

    @Test
    fun `oembed url addresses the canonical watch url`() {
        val link = parseHabitLink("https://www.youtube.com/shorts/$ID")
        assertEquals(
            "https://www.youtube.com/oembed?url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$ID&format=json",
            LinkPreviewStore.oEmbedUrlFor(link)
        )
        assertNull(LinkPreviewStore.oEmbedUrlFor(parseHabitLink("https://example.com")))
        assertEquals(
            "https://www.youtube.com/oembed?url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$ID&format=json",
            youtubeOEmbedUrl(ID)
        )
        assertEquals("https://i.ytimg.com/vi/$ID/mqdefault.jpg", youtubeThumbnailUrl(ID))
    }

    // ── Pasted text ────────────────────────────────────────────────────────

    @Test
    fun `pasted text splits into normalized distinct links`() {
        val parsed = splitPastedLinks("https://youtu.be/$ID\nexample.com/a   https://youtu.be/$ID")
        assertEquals(listOf("https://youtu.be/$ID", "https://example.com/a"), parsed.links)
        assertTrue(parsed.ignored.isEmpty())
    }

    @Test
    fun `words that are not links are skipped not mangled`() {
        // Copying a video from a browser may include its title
        val parsed = splitPastedLinks("My favourite video https://youtu.be/$ID")
        assertEquals(listOf("https://youtu.be/$ID"), parsed.links)
        assertEquals(listOf("My", "favourite", "video"), parsed.ignored)
    }

    @Test
    fun `paste wrapping is unwrapped and blank input yields nothing`() {
        assertEquals(listOf("https://example.com"), splitPastedLinks("<https://example.com>").links)
        assertEquals(listOf("https://example.com"), splitPastedLinks("\"https://example.com\"").links)
        val empty = splitPastedLinks("   \n  ")
        assertTrue(empty.links.isEmpty())
        assertTrue(empty.ignored.isEmpty())
    }

    // ── Persistence codec ──────────────────────────────────────────────────

    @Test
    fun `codec round trips habits links and order`() {
        val map = linkedMapOf(
            "Stretching" to listOf("https://youtu.be/$ID", "https://example.com/a,b?x=1|2"),
            "Reading" to listOf("obsidian://open?vault=V")
        )
        assertEquals(map, decodeLinkAssociations(encodeLinkAssociations(map)))
    }

    @Test
    fun `codec tolerates blank and malformed input`() {
        assertTrue(decodeLinkAssociations("").isEmpty())
        assertTrue(decodeLinkAssociations("   ").isEmpty())
        // Pairs without the key/value separator or without links are dropped
        val decoded = decodeLinkAssociations("noSeparatorHere|||Empty\u0000\n|||Ok\u0000https://a.com")
        assertEquals(mapOf("Ok" to listOf("https://a.com")), decoded)
    }

    @Test
    fun `codec preserves urls that contain commas and pipes`() {
        val maps = "https://www.google.com/maps/@52.52,13.40,17z"
        val encoded = encodeLinkAssociations(mapOf("Map" to listOf(maps, "https://e.com/a||b")))
        val decoded = decodeLinkAssociations(encoded)
        assertEquals(mapOf("Map" to listOf(maps, "https://e.com/a||b")), decoded)
    }
}
