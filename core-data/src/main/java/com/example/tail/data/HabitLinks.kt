package com.example.tail.data

import java.net.URI
import java.net.URLDecoder

/**
 * Pure helpers for habit LINK associations (see [AppSettings.habitLinkAssociations]).
 *
 * A habit carries an ordered list of links next to its app associations
 * ([AppSettings.habitAppAssociations]). On long-press a single app-or-link item
 * opens directly; several open the launcher popup. Every stored value is
 * normalized with [normalizeLongPressUri] — the same treatment the single
 * long-press URL gets — so https links and app deep links (`obsidian://…`,
 * `tel:…`) behave identically in both places.
 *
 * YouTube videos get first-class treatment because they are the common case
 * ("open this workout video"): the 11-character video id is parsed out of
 * every URL shape YouTube uses. The id yields a thumbnail URL without any API
 * key and lets the link be routed into the YouTube app instead of the browser.
 */

/** Package of the YouTube app — the preferred handler for youtube.com links. */
const val YOUTUBE_PACKAGE = "com.google.android.youtube"

/** How much a link is understood. Drives the preview and the preferred app. */
enum class LinkKind {
    /** A single YouTube video (watch / youtu.be / shorts / live / embed). */
    YOUTUBE_VIDEO,
    /** Another YouTube page (playlist, channel …) — opens in the YouTube app. */
    YOUTUBE_OTHER,
    /** Anything else — opened by the system's default handler. */
    GENERIC
}

/** A classified, display-ready view of one associated link. */
data class HabitLink(
    /** Normalized URI — this is the value that is stored and launched. */
    val url: String,
    val kind: LinkKind,
    /** YouTube's 11-character video id, or null. */
    val videoId: String?,
    /** Lower-case host without the `www.` prefix ("youtube.com"). */
    val host: String
) {
    val isYouTubeVideo: Boolean get() = kind == LinkKind.YOUTUBE_VIDEO

    /** Thumbnail derived from the video id (no API key needed). */
    val thumbnailUrl: String? get() = videoId?.let(::youtubeThumbnailUrl)

    /** App that should open this link, or null for the default handler. */
    val preferredApp: String? get() = if (kind == LinkKind.GENERIC) null else YOUTUBE_PACKAGE
}

// ── Classification ────────────────────────────────────────────────────────────

private val YOUTUBE_VIDEO_HOSTS = setOf(
    "youtube.com", "m.youtube.com", "music.youtube.com", "youtube-nocookie.com"
)
private val YOUTUBE_HOSTS = YOUTUBE_VIDEO_HOSTS + setOf("youtu.be")

/** Path segments whose SECOND segment is a video id (`/shorts/<id>`, `/embed/<id>`…). */
private val YOUTUBE_ID_PATH_PREFIXES = setOf("shorts", "live", "embed", "v", "e")

/** YouTube video ids are exactly 11 characters from this alphabet. */
private val YOUTUBE_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

/**
 * Parses a pasted or stored link into a [HabitLink]. Never throws: a value
 * that cannot be parsed is kept as a [LinkKind.GENERIC] link.
 */
fun parseHabitLink(rawUrl: String): HabitLink {
    val url = normalizeLongPressUri(rawUrl)
    val uri = parseUriOrNull(url)
    // Scheme-less URIs such as `tel:` have no host — fall back to the scheme.
    val host = uri?.host?.lowercase()?.removePrefix("www.")
        ?.takeIf { it.isNotEmpty() }
        ?: uri?.scheme?.lowercase()
        ?: url.take(30)
    val videoId = youtubeVideoId(url)
    val kind = when {
        videoId != null -> LinkKind.YOUTUBE_VIDEO
        host in YOUTUBE_HOSTS -> LinkKind.YOUTUBE_OTHER
        else -> LinkKind.GENERIC
    }
    return HabitLink(url = url, kind = kind, videoId = videoId, host = host)
}

/**
 * Extracts the 11-character video id from any YouTube video URL:
 *
 *  - `youtube.com/watch?v=<id>` (also `m.` / `music.` subdomains, extra
 *    params such as `&t=42s` or `&list=…` are ignored)
 *  - `youtu.be/<id>`
 *  - `youtube.com/shorts/<id>`, `/live/<id>`, `/embed/<id>`, `/v/<id>`, `/e/<id>`
 *  - `youtube-nocookie.com/embed/<id>`
 *
 * Returns null for playlists, channels, clips and anything that is not
 * recognizably a video.
 */
fun youtubeVideoId(url: String): String? {
    val uri = parseUriOrNull(normalizeLongPressUri(url)) ?: return null
    val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
    val candidate = when (host) {
        "youtu.be" -> uri.path.orEmpty().trim('/').substringBefore('/')
        in YOUTUBE_VIDEO_HOSTS -> {
            val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            when {
                segments.firstOrNull() == "watch" -> queryParam(uri.rawQuery, "v")
                segments.size >= 2 && segments[0] in YOUTUBE_ID_PATH_PREFIXES -> segments[1]
                else -> null
            }
        }
        else -> null
    }
    return candidate?.takeIf { YOUTUBE_VIDEO_ID.matches(it) }
}

/** True when [host] (lower-case, without `www.`) belongs to YouTube. */
fun isYouTubeHost(host: String): Boolean = host.lowercase().removePrefix("www.") in YOUTUBE_HOSTS

/**
 * Thumbnail of a YouTube video — served by YouTube's image CDN for every
 * public video, no API key. `mqdefault` is 320×180: crisp for list rows and
 * small enough to load instantly.
 */
fun youtubeThumbnailUrl(videoId: String): String = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

/**
 * What to show for a link that has no fetched title: (title, subtitle).
 * A video reads "YouTube video"; a web page shows its host and the path
 * beneath it (`en.wikipedia.org` / `/wiki/Habit`).
 */
fun linkFallbackLabels(link: HabitLink): Pair<String, String> {
    val uri = parseUriOrNull(link.url)
    val pathAndQuery = buildString {
        append(uri?.path.orEmpty())
        uri?.rawQuery?.let { append('?').append(it) }
    }
    return when {
        link.kind == LinkKind.YOUTUBE_VIDEO -> "YouTube video" to "youtube.com"
        pathAndQuery.isNotEmpty() && pathAndQuery != "/" -> link.host to pathAndQuery.take(60)
        else -> link.host to link.url
    }
}

/**
 * YouTube's public oEmbed endpoint — returns the video title and channel as
 * JSON without an API key. The video is addressed through its canonical
 * watch URL so shorts/live/embed links resolve as well.
 */
fun youtubeOEmbedUrl(videoId: String): String =
    "https://www.youtube.com/oembed?url=${encodeUriComponent("https://www.youtube.com/watch?v=$videoId")}&format=json"

// ── Paste parsing ─────────────────────────────────────────────────────────────

/** Result of parsing pasted text: usable links plus the words that were skipped. */
data class PastedLinks(val links: List<String>, val ignored: List<String>)

private val SCHEME_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val DOMAIN_TOKEN = Regex("^[\\p{L}0-9-]+(\\.[\\p{L}0-9-]+)+([/:?#].*)?$")

/**
 * Splits pasted text into links. Links may be separated by spaces or newlines
 * ("put in a link or links"); a token counts as a link when it has a URI
 * scheme or looks like a domain (`example.com/x`). Other words — e.g. a video
 * title copied along with its URL — are returned in [PastedLinks.ignored]
 * instead of being mangled into `https://My`. Duplicates collapse.
 */
fun splitPastedLinks(text: String): PastedLinks {
    val links = LinkedHashSet<String>()
    val ignored = mutableListOf<String>()
    for (token in text.trim().split(Regex("\\s+"))) {
        val t = token.trim('<', '>', '"')
        if (t.isEmpty()) continue
        if (SCHEME_PREFIX.containsMatchIn(t) || DOMAIN_TOKEN.matches(t)) {
            links.add(normalizeLongPressUri(t))
        } else {
            ignored.add(t)
        }
    }
    return PastedLinks(links = links.toList(), ignored = ignored)
}

// ── Persistence codec ─────────────────────────────────────────────────────────
// Format: "habitName\x00url1\nurl2|||habitName\x00url" — the same
// habit/separator layout as the other association settings, with newlines
// between list items. A normalized URI never contains a raw newline (it is
// percent-encoded), so no escaping is needed.

private const val LINK_PAIR_SEP = "|||"
private const val LINK_KV_SEP = "\u0000"

fun encodeLinkAssociations(links: Map<String, List<String>>): String =
    links.entries.joinToString(LINK_PAIR_SEP) { (habit, urls) ->
        "$habit$LINK_KV_SEP${urls.joinToString("\n")}"
    }

fun decodeLinkAssociations(raw: String): Map<String, List<String>> {
    if (raw.isBlank()) return emptyMap()
    return raw.split(LINK_PAIR_SEP).mapNotNull { pair ->
        val idx = pair.indexOf(LINK_KV_SEP)
        if (idx <= 0) return@mapNotNull null
        val urls = pair.substring(idx + LINK_KV_SEP.length)
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (urls.isEmpty()) null else pair.substring(0, idx) to urls
    }.toMap()
}

// ── Helpers ───────────────────────────────────────────────────────────────────

/** Lenient URI parse of a link — null when it is too malformed to parse. */
private fun parseUriOrNull(url: String): URI? = try {
    URI(url.trim())
} catch (_: Exception) {
    null
}

/** Value of [name] in a raw query string (`a=1&b=2`), URL-decoded, or null. */
private fun queryParam(rawQuery: String?, name: String): String? {
    if (rawQuery.isNullOrEmpty()) return null
    for (part in rawQuery.split('&')) {
        val eq = part.indexOf('=')
        if (eq <= 0) continue
        if (part.substring(0, eq) == name) {
            return try {
                URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            } catch (_: Exception) {
                part.substring(eq + 1)
            }
        }
    }
    return null
}
