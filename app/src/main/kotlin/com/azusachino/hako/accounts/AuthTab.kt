package com.azusachino.hako.accounts

import android.net.Uri
import androidx.compose.runtime.staticCompositionLocalOf
import com.azusachino.hako.core.model.TrackerId
import java.security.MessageDigest

/**
 * AC-84: the custom redirect scheme shared by Bangumi, AniList, and Hardcover OAuth redirects and
 * passed to `AuthTabIntent.launch`.
 */
const val AUTH_REDIRECT_SCHEME: String = "hako"

/**
 * AC-84: opens a tracker's OAuth authorize URL through `MainActivity`'s single registered
 * `AuthTabIntent` launcher. Ordinary links ("Get a token", source repository, Bangumi subject) keep
 * using `LocalUriHandler`.
 */
fun interface AuthTabOpener {
  fun open(tracker: TrackerId, url: String)
}

val LocalAuthTabOpener = staticCompositionLocalOf<AuthTabOpener> { AuthTabOpener { _, _ -> } }

/** AC-84: picks the tracker a `hako://` redirect URI belongs to by host, or `null` if unrelated. */
fun authRedirectTracker(uri: Uri?): TrackerId? {
  if (uri == null || uri.scheme != AUTH_REDIRECT_SCHEME) return null
  return when (uri.host) {
    AniListAuth.REDIRECT_HOST -> TrackerId.ANILIST
    BangumiRedirect.REDIRECT_HOST -> TrackerId.BANGUMI
    HardcoverRedirect.REDIRECT_HOST -> TrackerId.HARDCOVER
    else -> null
  }
}

/**
 * AC-84: SHA-256 hex digest of a redirect URI so deduplication and `savedInstanceState` never keep
 * raw access tokens or authorization codes.
 */
fun redirectDigest(uri: Uri): String {
  val bytes = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray())
  return buildString(bytes.size * 2) {
    for (byte in bytes) {
      val v = byte.toInt() and 0xFF
      append(HEX[v ushr 4])
      append(HEX[v and 0x0F])
    }
  }
}

private const val HEX = "0123456789abcdef"
