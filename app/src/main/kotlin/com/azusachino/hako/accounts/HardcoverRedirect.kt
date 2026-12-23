package com.azusachino.hako.accounts

import java.net.URLDecoder

/**
 * AC-83: Hardcover's OAuth 2.1 redirect on `hako://hardcover-auth` carries `code`, `state`, and
 * `iss` (RFC 9207) in the query string, or `error` / `error_description` on denial.
 */
object HardcoverRedirect {
  /** The redirect registered in Hardcover's developer app settings and in the manifest filter. */
  const val REDIRECT_URI: String = "hako://hardcover-auth"

  const val REDIRECT_SCHEME: String = "hako"

  const val REDIRECT_HOST: String = "hardcover-auth"

  sealed interface Redirect {
    data class Code(val code: String, val state: String?, val iss: String?) : Redirect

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
    return Redirect.Code(
      code = code,
      state = parameters["state"]?.takeIf { it.isNotBlank() },
      iss = parameters["iss"]?.takeIf { it.isNotBlank() },
    )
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
