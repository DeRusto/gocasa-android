package io.github.derusto.gocasa.display.update

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseCheckTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val api get() = "http://127.0.0.1:${server.address.port}/releases/latest"

    @After
    fun stop() = server.stop(0)

    private fun answer(status: Int, body: String) {
        server.createContext("/releases/latest") { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
    }

    private fun release(tag: String, vararg assets: String, draft: Boolean = false, prerelease: Boolean = false) = """
        {"tag_name": "$tag", "name": "GoCasa Display $tag", "draft": $draft, "prerelease": $prerelease,
         "assets": [${assets.joinToString { """{"name": "$it", "browser_download_url": "https://dl.example/$it"}""" }}]}
    """

    @Test
    fun aStableReleaseGivesItsVersionAndApk() {
        val json = release("v1.4.2", "gocasa-display-extension-1.4.2.zip", "gocasa-display-1.4.2.apk")
        assertEquals(
            LatestRelease("1.4.2", "https://dl.example/gocasa-display-1.4.2.apk"),
            ReleaseCheck.parse(json),
        )
    }

    @Test
    fun aReleaseWithoutTheApkAssetOffersNoUpdate() {
        assertNull(ReleaseCheck.parse(release("v1.4.2", "gocasa-display-extension-1.4.2.zip", "other.apk")))
    }

    @Test
    fun draftsPreReleasesAndOtherTagsAreNotStableReleases() {
        assertNull(ReleaseCheck.parse(release("v1.4.2", "gocasa-display-1.4.2.apk", draft = true)))
        assertNull(ReleaseCheck.parse(release("v1.4.2", "gocasa-display-1.4.2.apk", prerelease = true)))
        assertNull(ReleaseCheck.parse(release("v1.5.0-rc.1", "gocasa-display-1.5.0-rc.1.apk")))
        assertNull(ReleaseCheck.parse(release("latest", "gocasa-display-latest.apk")))
    }

    @Test
    fun newerComparesEachNumberNotTheText() {
        assertTrue(ReleaseCheck.isNewer("0.1.0", "0.0.0"))
        assertTrue(ReleaseCheck.isNewer("1.10.0", "1.9.3"))
        assertTrue(ReleaseCheck.isNewer("2.0.0", "1.99.99"))
        assertFalse(ReleaseCheck.isNewer("1.4.2", "1.4.2"))
        assertFalse(ReleaseCheck.isNewer("1.4.1", "1.4.2"))
        assertFalse(ReleaseCheck.isNewer("1.9.3", "1.10.0"))
    }

    @Test
    fun anInstalledVersionThatIsNotXYZIsTreatedAsOlder() {
        assertTrue(ReleaseCheck.isNewer("1.0.0", "dev"))
    }

    @Test
    fun fetchReadsTheLatestRelease() {
        answer(200, release("v0.3.0", "gocasa-display-0.3.0.apk"))
        assertEquals(
            ReleaseCheck.Result.Checked(LatestRelease("0.3.0", "https://dl.example/gocasa-display-0.3.0.apk")),
            ReleaseCheck.fetch(api),
        )
    }

    @Test
    fun noPublishedReleaseYetIsACheckWithNothingNew() {
        // GitHub answers 404 until the first stable release is published.
        answer(404, """{"message": "Not Found"}""")
        assertEquals(ReleaseCheck.Result.Checked(null), ReleaseCheck.fetch(api))
    }

    @Test
    fun aServerErrorOrGarbageIsAFailedCheck() {
        answer(503, "")
        assertEquals(ReleaseCheck.Result.Failed, ReleaseCheck.fetch(api))
    }

    @Test
    fun anUnreadableBodyIsAFailedCheck() {
        answer(200, "<html>rate limited</html>")
        assertEquals(ReleaseCheck.Result.Failed, ReleaseCheck.fetch(api))
    }

    @Test
    fun nothingListeningIsAFailedCheck() {
        server.start()
        val closed = api
        server.stop(0)
        assertEquals(ReleaseCheck.Result.Failed, ReleaseCheck.fetch(closed))
    }
}
