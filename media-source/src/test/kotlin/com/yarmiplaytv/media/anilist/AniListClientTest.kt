package com.yarmiplaytv.media.anilist

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AniListClientTest {
    @Test
    fun theSignInLinkCarriesOnlyWhatAniListsImplicitGrantTakes() {
        // With a redirect_uri, AniList answers unsupported_grant_type; it returns to the client's registered URL.
        val url = AniListClient("58439").authorizeUrl().toHttpUrl()
        assertEquals("https://anilist.co/api/v2/oauth/authorize", url.newBuilder().query(null).build().toString())
        assertEquals(setOf("client_id", "response_type"), url.queryParameterNames)
        assertEquals("58439", url.queryParameter("client_id"))
        assertEquals("token", url.queryParameter("response_type"))
    }

    @Test
    fun nullGraphqlObjectsDoNotCrashViewerOrMedia() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"Viewer":{"id":1,"name":"A","avatar":null,"mediaListOptions":null}}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"Media":{"id":7,"title":null,"synonyms":[null,"Alt",{"x":1}],"relations":null,"coverImage":null,"startDate":null}}}""",
            ),
        )
        server.start()
        try {
            val client = AniListClient("1", apiUrl = server.url("/").toString().trimEnd('/'))
            client.tokens = AniListTokens("token", Long.MAX_VALUE)
            val account = client.viewer()
            assertEquals(1, account.userId)
            assertEquals("A", account.userName)
            assertNull(account.avatarUrl)
            assertEquals(AniListScoreFormat.POINT_10.api, account.scoreFormat)
            val anime = client.anime(7)
            assertEquals(7, anime.id)
            assertEquals("Anime #7", anime.title)
            assertNull(anime.coverUrl)
            assertNull(anime.seasonYear)
            assertTrue(anime.relations.isEmpty())
            assertEquals(listOf("Alt"), anime.synonyms)
        } finally {
            server.shutdown()
        }
    }
}
