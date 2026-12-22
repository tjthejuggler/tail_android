package com.example.tail

import com.example.tail.data.AppSettings
import com.example.tail.data.bridge.bridgeCandidates
import com.example.tail.data.bridge.bridgeConnectionFrom
import com.example.tail.data.bridge.garminProxyCandidates
import com.example.tail.data.bridge.garminProxyCandidatesLaptopFirst
import com.example.tail.data.bridge.remoteBridgeConnectionFrom
import com.example.tail.data.bridge.remoteProxyUrlFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Server-candidate ordering for the two Tail deployments (always-on remote
 * server + laptop). Regular syncs must try the remote first so data keeps
 * flowing with the laptop off; the laptop-first variants exist only where the
 * laptop is the better source.
 */
class BridgeEndpointsTest {

    private val laptop = "http://192.168.1.100:8000"
    private val remote = "http://100.64.91.104"

    private fun settings(
        proxy: String = laptop,
        remoteHost: String = remote,
        token: String = "secret"
    ) = AppSettings(
        garminProxyUrl = proxy,
        remoteHostUrl = remoteHost,
        garminAppToken = token
    )

    @Test
    fun `garmin proxies are remote first`() {
        assertEquals(
            listOf("http://100.64.91.104:8000", "http://192.168.1.100:8000"),
            garminProxyCandidates(settings())
        )
    }

    @Test
    fun `laptop-first variant swaps the order`() {
        assertEquals(
            listOf("http://192.168.1.100:8000", "http://100.64.91.104:8000"),
            garminProxyCandidatesLaptopFirst(settings())
        )
    }

    @Test
    fun `bridges are remote first on port 8001`() {
        assertEquals(
            listOf(
                "http://100.64.91.104:8001" to "secret",
                "http://192.168.1.100:8001" to "secret"
            ),
            bridgeCandidates(settings())
        )
    }

    @Test
    fun `remote server alone is enough`() {
        val s = settings(proxy = "")
        assertEquals(listOf("http://100.64.91.104:8000"), garminProxyCandidates(s))
        assertEquals(listOf("http://100.64.91.104:8001" to "secret"), bridgeCandidates(s))
    }

    @Test
    fun `laptop alone is enough when no remote host is set`() {
        val s = settings(remoteHost = "")
        assertEquals(listOf("http://192.168.1.100:8000"), garminProxyCandidates(s))
        assertEquals("", remoteProxyUrlFrom(""))
        assertNull(remoteBridgeConnectionFrom("", "secret"))
    }

    @Test
    fun `no token means no candidates`() {
        val s = settings(token = "")
        assertEquals(emptyList<String>(), garminProxyCandidates(s))
        assertEquals(emptyList<Pair<String, String>>(), bridgeCandidates(s))
        assertNull(bridgeConnectionFrom(laptop, ""))
    }

    @Test
    fun `same server for both is listed once`() {
        val s = settings(proxy = "$remote:8000", remoteHost = remote)
        assertEquals(listOf("http://100.64.91.104:8000"), garminProxyCandidates(s))
        assertEquals(listOf("http://100.64.91.104:8001" to "secret"), bridgeCandidates(s))
    }

    @Test
    fun `a port-less laptop url is never rewritten to the proxy port`() {
        // Verbatim, as every Garmin call has always used it: a URL without a
        // port means whatever serves on 80/443 (e.g. `tailscale serve`).
        val s = settings(proxy = "http://twain.tailc7cd46.ts.net")
        assertEquals(
            listOf("http://100.64.91.104:8000", "http://twain.tailc7cd46.ts.net"),
            garminProxyCandidates(s)
        )
    }

    @Test
    fun `unusable laptop url is skipped`() {
        val s = settings(proxy = "twain")   // bare hostname: java.net.URI has no host
        assertEquals(listOf("http://100.64.91.104:8000"), garminProxyCandidates(s))
        assertEquals(1, bridgeCandidates(s).size)
    }

    @Test
    fun `a non-default laptop proxy port is kept verbatim`() {
        val s = settings(proxy = "http://192.168.1.100:8443/")
        assertEquals(
            listOf("http://100.64.91.104:8000", "http://192.168.1.100:8443"),
            garminProxyCandidates(s)
        )
    }

    @Test
    fun `trailing slash and whitespace are normalised`() {
        assertEquals(
            "http://100.64.91.104:8001" to "secret",
            remoteBridgeConnectionFrom("  $remote/ ", "secret")
        )
        assertEquals("http://100.64.91.104:8000", remoteProxyUrlFrom(" $remote/"))
    }
}
