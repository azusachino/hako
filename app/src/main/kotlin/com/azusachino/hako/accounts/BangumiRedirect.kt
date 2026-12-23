package com.azusachino.hako.accounts

import java.net.URLDecoder

/**
 * AC-39: Bangumi's authorization code grant comes back on `hako://bangumi-auth` with `code` and
 * `state` in the **query**, not in the fragment AniList's implicit grant uses. Source:
 * [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md).
 *
 * Only the redirect is parsed here; the exchange, the tokens and the refresh are
 * [BangumiSession]'s, and deciding whether a redirect is the one this app started is
 * [AccountSignIn]'s, because only it holds the `state` it generated.
 */
object BangumiRedirect {
  /** The redirect registered at <https://bgm.tv/dev/app> and in the manifest's filter. */
  const val REDIRECT_URI: String = "hako://bangumi-auth"

  const val REDIRECT_SCHEME: String = "hako"

  const val REDIRECT_HOST: String = "bangumi-auth"

  /** What a redirect's query carried. */
  sealed interface Redirect {
    /** The [state] comes back exactly as it was sent, which is what ties it to one attempt. */
    data class Code(val code: String, val state: String?) : Redirect

    data class Denied(val description: String) : Redirect

    data object Missing : Redirect
  }

  fun parseRedirect(query: String?): Redirect {
    val parameters = parameters(query) ?: return Redirect.Missing
    val error = parameters["error"]?.takeIf { it.isNotBlank() }
    if (error != null) {
      return Redirect.Denied(parameters["error_description"]?.takeIf { it.isNotBlank() } ?: error)
    }
    val code = parameters["code"]?.takeIf { it.isNotBlank() } ?: return Redirect.Missing
    return Redirect.Code(code, parameters["state"]?.takeIf { it.isNotBlank() })
  }

  private fun parameters(query: String?): Map<String, String>? =
    try {
      query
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
