package com.azusachino.hako.accounts

import org.junit.Assert.assertEquals
import org.junit.Test

/** AC-83: parsing Hardcover's redirect query parameters (`code`, `state`, `iss`, or `error`). */
class HardcoverRedirectTest {
  @Test
  fun parsesCodeStateAndIssuer() {
    assertEquals(
      HardcoverRedirect.Redirect.Code(
        code = "test-code",
        state = "test-state",
        iss = "https://api.hardcover.app",
      ),
      HardcoverRedirect.parseRedirect(
        "code=test-code&state=test-state&iss=https%3A%2F%2Fapi.hardcover.app",
      ),
    )
  }

  @Test
  fun parsesDenialWithDescription() {
    assertEquals(
      HardcoverRedirect.Redirect.Denied("user denied"),
      HardcoverRedirect.parseRedirect("error=access_denied&error_description=user+denied"),
    )
  }

  @Test
  fun missingCodeReturnsMissing() {
    assertEquals(
      HardcoverRedirect.Redirect.Missing,
      HardcoverRedirect.parseRedirect("state=test-state&iss=https%3A%2F%2Fapi.hardcover.app"),
    )
    assertEquals(HardcoverRedirect.Redirect.Missing, HardcoverRedirect.parseRedirect(null))
  }

  @Test
  fun malformedPercentEncodingReturnsMissing() {
    assertEquals(
      HardcoverRedirect.Redirect.Missing,
      HardcoverRedirect.parseRedirect("code=%zz&state=test-state"),
    )
  }
}
