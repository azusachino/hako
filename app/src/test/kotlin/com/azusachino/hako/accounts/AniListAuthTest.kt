package com.azusachino.hako.accounts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-3: the implicit grant's authorize URL and the redirect fragment. AniList puts the token in the
 * fragment; the error case carries `error` and `error_description` there too. Source:
 * <https://docs.anilist.co/guide/auth/implicit>.
 */
class AniListAuthTest {
  @Test
  fun authorizeUrlNamesTheClientIdAndTheTokenGrant() {
    val url = AniListAuth.authorizeUrl("test-client-id")

    assertEquals(
      "https://anilist.co/api/v2/oauth/authorize?client_id=test-client-id&response_type=token",
      url,
    )
  }

  @Test
  fun redirectFragmentCarriesTheAccessToken() {
    val redirect =
      AniListAuth.parseRedirect("access_token=test-access-token&token_type=Bearer&expires_in=12345")

    assertEquals(AniListAuth.Redirect.Token("test-access-token"), redirect)
  }

  @Test
  fun redirectFragmentCarriesADenial() {
    val redirect = AniListAuth.parseRedirect("error=access_denied&error_description=No+thanks")

    assertEquals(AniListAuth.Redirect.Denied("No thanks"), redirect)
  }

  @Test
  fun redirectWithoutATokenOrAnErrorIsMissing() {
    assertEquals(AniListAuth.Redirect.Missing, AniListAuth.parseRedirect(null))
    assertEquals(AniListAuth.Redirect.Missing, AniListAuth.parseRedirect(""))
    assertEquals(AniListAuth.Redirect.Missing, AniListAuth.parseRedirect("token_type=Bearer"))
    assertNull(AniListAuth.parseRedirect("access_token=").accessTokenOrNull())
  }

  @Test
  fun malformedPercentEncodingReturnsMissing() {
    assertEquals(
      AniListAuth.Redirect.Missing,
      AniListAuth.parseRedirect("access_token=%zz&token_type=Bearer"),
    )
  }

  private fun AniListAuth.Redirect.accessTokenOrNull(): String? =
    (this as? AniListAuth.Redirect.Token)?.accessToken
}
