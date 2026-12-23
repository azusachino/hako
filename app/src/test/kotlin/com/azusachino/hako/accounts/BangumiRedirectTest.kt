package com.azusachino.hako.accounts

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AC-39: Bangumi's redirect carries `code` and `state` in the query. Source:
 * [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md).
 */
class BangumiRedirectTest {
  @Test
  fun theQueryCarriesTheCodeAndTheState() {
    assertEquals(
      BangumiRedirect.Redirect.Code("test-code", "test-state"),
      BangumiRedirect.parseRedirect("code=test-code&state=test-state"),
    )
  }

  /** A code without a state is still read, so the caller can refuse it for the state's absence. */
  @Test
  fun aCodeWithoutAStateIsStillRead() {
    assertEquals(
      BangumiRedirect.Redirect.Code("test-code", null),
      BangumiRedirect.parseRedirect("code=test-code"),
    )
  }

  /** Percent-encoding is decoded, so a state that travelled as one query value comes back whole. */
  @Test
  fun theCodeIsDecoded() {
    assertEquals(
      BangumiRedirect.Redirect.Code("a b/c", "s t/u"),
      BangumiRedirect.parseRedirect("code=a+b%2Fc&state=s+t%2Fu"),
    )
  }

  @Test
  fun theQueryCarriesADenial() {
    assertEquals(
      BangumiRedirect.Redirect.Denied("No thanks"),
      BangumiRedirect.parseRedirect("error=access_denied&error_description=No+thanks"),
    )
  }

  @Test
  fun aQueryWithoutACodeOrAnErrorIsMissing() {
    assertEquals(BangumiRedirect.Redirect.Missing, BangumiRedirect.parseRedirect(null))
    assertEquals(BangumiRedirect.Redirect.Missing, BangumiRedirect.parseRedirect(""))
    assertEquals(
      BangumiRedirect.Redirect.Missing,
      BangumiRedirect.parseRedirect("state=test-state"),
    )
    assertEquals(BangumiRedirect.Redirect.Missing, BangumiRedirect.parseRedirect("code="))
  }

  @Test
  fun malformedPercentEncodingReturnsMissing() {
    assertEquals(
      BangumiRedirect.Redirect.Missing,
      BangumiRedirect.parseRedirect("code=%zz&state=test-state"),
    )
  }
}
