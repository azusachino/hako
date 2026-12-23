package com.azusachino.hako.accounts

import java.net.URLDecoder

/**
 * AC-3's AniList half: the implicit grant's authorize URL and the redirect fragment it returns.
 *
 * AniList documents the flow at <https://docs.anilist.co/guide/auth/implicit>: redirect the browser
 * to `/api/v2/oauth/authorize?client_id=<id>&response_type=token`, and the approved redirect comes
 * back with the JWT `access_token` in the URL *fragment*, not the query.
 */
object AniListAuth {
  /** The redirect registered in the AniList application settings and in the manifest's filter. */
  const val REDIRECT_URI: String = "hako://anilist-auth"

  const val REDIRECT_SCHEME: String = "hako"

  const val REDIRECT_HOST: String = "anilist-auth"

  private const val AUTHORIZE_ENDPOINT = "https://anilist.co/api/v2/oauth/authorize"

  fun authorizeUrl(clientId: String): String =
    "$AUTHORIZE_ENDPOINT?client_id=$clientId&response_type=token"

  /** What a redirect fragment carried. */
  sealed interface Redirect {
    data class Token(val accessToken: String) : Redirect

    data class Denied(val description: String) : Redirect

    data object Missing : Redirect
  }

  fun parseRedirect(fragment: String?): Redirect {
    val parameters = parameters(fragment) ?: return Redirect.Missing
    val error = parameters["error"]?.takeIf { it.isNotBlank() }
    if (error != null) {
      return Redirect.Denied(parameters["error_description"]?.takeIf { it.isNotBlank() } ?: error)
    }
    val token = parameters["access_token"]?.takeIf { it.isNotBlank() } ?: return Redirect.Missing
    return Redirect.Token(token)
  }

  private fun parameters(fragment: String?): Map<String, String>? =
    try {
      fragment
        .orEmpty()
        .split('&')
        .mapNotNull { part ->
          val separator = part.indexOf('=')
          if (separator <= 0) null
          else decode(part.substring(0, separator)) to decode(part.substring(separator + 1))
        }
        .toMap()
    } catch (_: IllegalArgumentException) {
      null
    }

  private fun decode(value: String): String = URLDecoder.decode(value, "UTF-8")
}
