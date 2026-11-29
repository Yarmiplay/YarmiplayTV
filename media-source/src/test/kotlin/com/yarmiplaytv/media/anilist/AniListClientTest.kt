package com.yarmiplaytv.media.anilist

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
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
}
