package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerId

/**
 * What a tracker's row shows and how it is signed in, in one place so the trackers list (AC-49) and
 * the accounts screen (AC-1 to AC-4) cannot drift apart.
 */

/** AC-49: the name a tracker is drawn with. */
fun TrackerId.label(): String =
  when (this) {
    TrackerId.BANGUMI -> "Bangumi"
    TrackerId.ANILIST -> "AniList"
    TrackerId.HARDCOVER -> "Hardcover"
  }

/** AC-49: a row shows the tracker's logo or, without one, this initial. */
fun TrackerId.initial(): Char = label().first()

/**
 * AC-3: Bangumi and AniList sign in through the browser only — their token fields and paste
 * fallbacks are gone — so the browser grant is the whole way in for both.
 */
fun TrackerId.signsInWithBrowser(): Boolean = !takesToken()

/**
 * AC-40: Hardcover issues personal tokens and has no browser grant of its own, so its token is the
 * one paste the app still offers.
 */
fun TrackerId.takesToken(): Boolean = this == TrackerId.HARDCOVER

/** AC-40: the page the owner copies a token from; only Hardcover has one. */
fun TrackerId.tokenPageUrl(): String? = if (takesToken()) HARDCOVER_TOKEN_PAGE else null

/**
 * AC-3 and AC-39: why the browser sign-in cannot start, which is a client id (and, for Bangumi, a
 * secret) missing from gitignored `local.properties`.
 */
fun TrackerId.browserSignInBlocked(): String? =
  when (this) {
    TrackerId.BANGUMI ->
      "Set hako.bangumi.clientId and hako.bangumi.clientSecret in local.properties to sign in " +
        "with Bangumi."
    TrackerId.ANILIST -> "Set hako.anilist.clientId in local.properties to sign in with AniList."
    TrackerId.HARDCOVER -> null
  }
