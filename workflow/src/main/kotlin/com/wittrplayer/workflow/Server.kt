package com.wittrplayer.workflow

import com.sun.net.httpserver.HttpExchange
import com.google.gson.Gson
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import java.util.Random
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.net.ssl.SSLContext
import kotlin.math.PI
import kotlin.math.sin

/** An episode of a made-up podcast. Its audio is a tone of [seconds]. */
class Episode(val podcast: Int, val n: Int, val title: String, val published: Long, val seconds: Int) {
    val guid get() = "wf-$podcast-$n"
    val path get() = "/p$podcast/e$n.wav"
    val bytes get() = Tone.HEADER + seconds.toLong() * Tone.RATE
}

/** How a feed answers. */
enum class FeedMode { OK, FAILS, HANGS, SLOW }

/** How the audio is served. BREAKS: the connection is cut after a few seconds of audio. FAILS: the server has a problem. GONE: it is not there. */
enum class AudioMode { OK, BREAKS, FAILS, GONE }

/** A made-up podcast. */
class Podcast(val k: Int, val title: String, val colour: Int) {
    val episodes = mutableListOf<Episode>()
    @Volatile var mode = FeedMode.OK
    /** Moved for good: the first address answers with the new one. */
    @Volatile var hasMoved = false
    val firstPath get() = "/p$k/feed.xml"
    val path get() = if (hasMoved) "/new/p$k/feed.xml" else firstPath
    /** An address of long ago, where nothing is any more. The directory knows the one of now. */
    val lostPath get() = "/lost/p$k/feed.xml"
}

/** One request of the app, as the server saw it. */
class Request(val at: Long, val method: String, val path: String, val range: String?, val net: Net, val status: Int)

/**
 * The fake podcast server of one run. It listens on the PC itself only; an emulator reaches the PC at 10.0.2.2. Everything it serves
 * is made up, and it writes down every request, with the connection that the device had at that moment.
 */
class FakeServer(random: Random, podcasts: Int, catalogue: IntRange, private val now: () -> Long, private val net: () -> Net) {
    val podcasts = mutableListOf<Podcast>()
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    /** Slow mode: every answer waits this long, and audio comes at this many bytes a second (0 is as fast as it goes). */
    @Volatile var latency = 0L
    @Volatile var bytesPerSecond = 0
    @Volatile var audio = AudioMode.OK
    private val words = Words(random)
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 50)
    val port: Int get() = server.address.port
    /** As the device sees it. */
    val base get() = "http://10.0.2.2:$port"

    init {
        repeat(podcasts) { k ->
            val podcast = Podcast(k + 1, words.podcast(), random.nextInt(0xFFFFFF))
            // A back catalogue: more than any "keep" limit of a persona, one episode a day back from yesterday
            val count = catalogue.first + random.nextInt(catalogue.last - catalogue.first + 1)
            for (i in count downTo 1) publish(podcast, now() - i * DAY + random.nextInt(6 * 3600) * 1000L, random)
            this.podcasts += podcast
        }
        server.executor = Executors.newCachedThreadPool { Thread(it, "fake-server").apply { isDaemon = true } }
        server.createContext("/") { exchange -> runCatching { handle(exchange) }; exchange.close() }
        server.start()
    }

    private var directory: HttpsServer? = null
    /** The port of [openDirectory], or 0 while it is closed. */
    val directoryPort: Int get() = directory?.address?.port ?: 0

    /** The podcast directory that the app searches, with the podcasts of this server in it. See [Directory] for how a device gets here. */
    fun openDirectory(tls: SSLContext) {
        directory = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 50).apply {
            httpsConfigurator = HttpsConfigurator(tls)
            executor = Executors.newCachedThreadPool { Thread(it, "fake-directory").apply { isDaemon = true } }
            createContext("/") { exchange -> runCatching { answerSearch(exchange) }; exchange.close() }
            start()
        }
    }

    private fun answerSearch(exchange: HttpExchange) {
        val query = exchange.requestURI.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        requests.add(Request(now(), exchange.requestMethod, "/directory" + exchange.requestURI.path, null, net(), 200))
        if (latency > 0) Thread.sleep(latency)
        val asked = query["term"]?.lowercase()?.split(Regex("\\W+"))?.filter { it.length > 2 }
        val ids = query["id"]?.split(',')?.mapNotNull { it.toIntOrNull() }
        val found = podcasts.filter { p ->
            if (ids != null) p.k in ids else asked != null && asked.isNotEmpty() && asked.all { it in p.title.lowercase() }
        }
        val results = found.map { p ->
            val newest = p.episodes.maxByOrNull { it.published }
            if (query["entity"] == "podcastEpisode") mapOf(
                "wrapperType" to "podcastEpisode", "collectionId" to p.k, "trackName" to newest?.title,
                "releaseDate" to newest?.let { Instant.ofEpochMilli(it.published / 1000 * 1000).toString() }
            ) else mapOf(
                "wrapperType" to "track", "collectionId" to p.k, "trackName" to p.title, "artistName" to "The rig", "feedUrl" to base + p.path,
                "artworkUrl100" to "$base/p${p.k}/art.png"
            )
        }
        val body = Gson().toJson(mapOf("resultCount" to results.size, "results" to results)).toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    fun stop() {
        server.stop(0)
        directory?.stop(0)
    }

    fun publish(podcast: Podcast, at: Long, random: Random): Episode {
        val n = (podcast.episodes.maxOfOrNull { it.n } ?: 0) + 1
        return Episode(podcast.k, n, words.episode(n), at, 40 + random.nextInt(50)).also { podcast.episodes += it }
    }

    fun episode(path: String): Episode? = podcasts.firstNotNullOfOrNull { p -> p.episodes.firstOrNull { it.path == path } }
    fun episodeByGuid(guid: String): Episode? = podcasts.firstNotNullOfOrNull { p -> p.episodes.firstOrNull { it.guid == guid } }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val range = exchange.requestHeaders.getFirst("Range")
        val started = now()
        val state = net()
        fun log(status: Int) = requests.add(Request(started, exchange.requestMethod, path, range, state, status))
        fun send(status: Int, type: String, body: ByteArray, from: Long = 0, total: Long = body.size.toLong()) {
            exchange.responseHeaders.add("Content-Type", type)
            if (status == 206) exchange.responseHeaders.add("Content-Range", "bytes $from-${from + body.size - 1}/$total")
            if (type.startsWith("audio")) exchange.responseHeaders.add("Accept-Ranges", "bytes")
            log(status)
            if (exchange.requestMethod == "HEAD") {
                exchange.responseHeaders.add("Content-Length", body.size.toString())
                exchange.sendResponseHeaders(status, -1)
                return
            }
            exchange.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isEmpty()) return
            if (audio == AudioMode.BREAKS && type.startsWith("audio")) {
                // A promise of the whole file, eight seconds of it, and then nothing: the connection closes under the app
                exchange.responseBody.write(body, 0, minOf(body.size, 8 * Tone.RATE))
                exchange.responseBody.flush()
                return
            }
            val rate = bytesPerSecond
            exchange.responseBody.use { out ->
                if (rate <= 0 || !type.startsWith("audio")) out.write(body)
                else for (at in body.indices step rate / 4) {
                    out.write(body, at, minOf(rate / 4, body.size - at)); out.flush(); Thread.sleep(250)
                }
            }
        }
        if (latency > 0) Thread.sleep(latency)
        val feed = podcasts.firstOrNull { path == it.firstPath || path == "/new" + it.firstPath }
        val episode = episode(path)
        when {
            feed != null -> {
                when (feed.mode) {
                    FeedMode.FAILS -> return send(503, "text/plain", "The server has a problem".toByteArray())
                    FeedMode.HANGS -> {
                        // No answer at all, until the rig lets go or the app gives up
                        var waited = 0
                        while (feed.mode == FeedMode.HANGS && waited++ < 240) Thread.sleep(500)
                        log(0)
                        return
                    }
                    FeedMode.SLOW -> Thread.sleep(4000)
                    FeedMode.OK -> {}
                }
                if (feed.hasMoved && path == feed.firstPath) {
                    exchange.responseHeaders.add("Location", base + feed.path)
                    return send(301, "text/plain", ByteArray(0))
                }
                send(200, "application/rss+xml; charset=utf-8", rss(feed).toByteArray())
            }
            episode != null && audio == AudioMode.FAILS -> send(503, "text/plain", "The server has a problem".toByteArray())
            episode != null && audio == AudioMode.GONE -> send(404, "text/plain", "Not here".toByteArray())
            episode != null -> {
                val all = Tone.wav(episode.seconds)
                val match = range?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
                if (match == null) send(200, "audio/x-wav", all)
                else {
                    val from = match.groupValues[1].toLong()
                    val to = match.groupValues[2].toLongOrNull()?.coerceAtMost(all.size - 1L) ?: (all.size - 1L)
                    if (from >= all.size || from > to) {
                        exchange.responseHeaders.add("Content-Range", "bytes */${all.size}")
                        send(416, "text/plain", ByteArray(0))
                    } else send(206, "audio/x-wav", all.copyOfRange(from.toInt(), to.toInt() + 1), from, all.size.toLong())
                }
            }
            path.endsWith("/art.png") -> {
                val podcast = podcasts.firstOrNull { path == "/p${it.k}/art.png" }
                if (podcast == null) send(404, "text/plain", "Not here".toByteArray()) else send(200, "image/png", art(podcast.colour))
            }
            else -> send(404, "text/plain", "Not here".toByteArray())
        }
    }

    private fun rss(podcast: Podcast): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<rss version=\"2.0\" xmlns:itunes=\"http://www.itunes.com/dtds/podcast-1.0.dtd\"><channel>\n")
        append("<title>${podcast.title}</title><link>$base/p${podcast.k}/</link><language>en</language>\n")
        append("<description>A made-up podcast for the workflow tests of WittrPlayer.</description>\n")
        append("<itunes:author>The rig</itunes:author><itunes:image href=\"$base/p${podcast.k}/art.png\"/>\n")
        for (episode in podcast.episodes.sortedByDescending { it.published }) {
            append("<item><title>${episode.title}</title><guid isPermaLink=\"false\">${episode.guid}</guid>")
            append("<pubDate>${RFC_1123.format(Instant.ofEpochMilli(episode.published).atOffset(ZoneOffset.UTC))}</pubDate>")
            append("<description>${episode.title}. Made up, and ${episode.seconds} seconds long.</description>")
            append("<itunes:duration>${episode.seconds}</itunes:duration>")
            append("<enclosure url=\"$base${episode.path}\" length=\"${episode.bytes}\" type=\"audio/x-wav\"/></item>\n")
        }
        append("</channel></rss>\n")
    }

    private fun art(colour: Int): ByteArray {
        val image = BufferedImage(96, 96, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 96) for (y in 0 until 96) image.setRGB(x, y, if ((x / 24 + y / 24) % 2 == 0) colour else colour xor 0x404040)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    companion object {
        const val DAY = 86_400_000L
        private val RFC_1123 = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
    }
}

/** A quiet tone as a WAV file: 8000 samples a second of one byte each, so a minute is under half a megabyte. */
object Tone {
    const val RATE = 8000
    const val HEADER = 44
    private val made = HashMap<Int, ByteArray>()

    @Synchronized
    fun wav(seconds: Int): ByteArray = made.getOrPut(seconds) {
        val samples = seconds * RATE
        val out = ByteArray(HEADER + samples)
        fun text(at: Int, value: String) = value.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
        fun number(at: Int, value: Int, size: Int) = repeat(size) { out[at + it] = (value shr (8 * it)).toByte() }
        text(0, "RIFF"); number(4, 36 + samples, 4); text(8, "WAVE"); text(12, "fmt "); number(16, 16, 4); number(20, 1, 2); number(22, 1, 2)
        number(24, RATE, 4); number(28, RATE, 4); number(32, 1, 2); number(34, 8, 2); text(36, "data"); number(40, samples, 4)
        for (i in 0 until samples) out[HEADER + i] = (128 + 20 * sin(2 * PI * 330 * i / RATE)).toInt().toByte()
        out
    }
}

/**
 * Made-up names, some of them long. No word has more than twelve letters: a longer one cannot fit on a line of a small phone at
 * large text, and then a broken word would say nothing about the app.
 */
class Words(private val random: Random) {
    private val used = HashSet<String>()
    private fun pick(list: List<String>) = list[random.nextInt(list.size)]

    fun podcast(): String {
        while (true) {
            val name = when (random.nextInt(4)) {
                0 -> "The ${pick(ADJECTIVES)} ${pick(NOUNS)}"
                1 -> "${pick(NOUNS)} and ${pick(NOUNS)}"
                2 -> "${pick(ADJECTIVES)} ${pick(NOUNS)} with ${pick(PEOPLE)}"
                else -> "${pick(NOUNS)} ${pick(listOf("Weekly", "Daily", "Hour", "Notebook", "Dispatch"))}"
            }
            if (used.add(name)) return name
        }
    }

    /** No two episodes of a run have the same title: the rig finds an episode on screen by its title. */
    fun episode(n: Int): String {
        for (attempt in 1..Int.MAX_VALUE) {
            val title = when (random.nextInt(5)) {
                0 -> "$n: ${pick(TOPICS)}"
                1 -> "${pick(TOPICS)}, and what ${pick(PEOPLE)} said about it afterwards"
                2 -> "${pick(PEOPLE)} on ${pick(TOPICS).replaceFirstChar { it.lowercase() }}"
                3 -> "${pick(NOUNS)} number $n"
                else -> "${pick(TOPICS)} (part ${1 + random.nextInt(9)})"
            }.let { if (attempt <= 200) it else "$it, take ${used.size}" }   // with very many podcasts the names run out
            if (used.add(title)) return title
        }
        error("no name left")
    }

    /** For what is no podcast, such as a book: two words. */
    fun book(): String {
        while (true) "${pick(ADJECTIVES)} ${pick(NOUNS)}".let { if (used.add(it)) return it }
    }
    fun person(): String = pick(PEOPLE)

    private companion object {
        val ADJECTIVES = listOf("Quiet", "Curious", "Unhurried", "Northern", "Accidental", "Second", "Long", "Borrowed", "Everyday", "Late")
        val NOUNS = listOf("Lantern", "Harbour", "Kitchen", "Timetable", "Orchard", "Workshop", "Almanac", "Signal", "Footpath", "Ledger", "Tide", "Atlas")
        val PEOPLE = listOf("Ada Brook", "Tom Ferrier", "Nell Okafor", "Sam Whitlow", "Ines Marsh", "Joe Pemberton")
        val TOPICS = listOf(
            "Why the tide comes in", "A short history of the bicycle bell", "Bread", "The year without a summer", "How lighthouses were paid for",
            "Counting sheep for a living", "What a timetable promises", "Mistakes about magnets", "Rain",
            "The last telegram", "Maps that lie on purpose", "A most unusual afternoon", "Left-handed tools",
            "Where the apostrophe went", "Keeping bees in a city", "The colour of old photographs"
        )
    }
}
