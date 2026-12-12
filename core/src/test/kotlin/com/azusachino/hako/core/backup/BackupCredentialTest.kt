package com.azusachino.hako.core.backup

import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AC-52 and AC-53: the document carries no token, no client secret and no account name. ADR 0004
 * closes the two ways a secret could reach a file — the model has no field for one, and the
 * settings it copies are the preferences, which hold none. Both halves are checked here: the shape,
 * by walking the document's own descriptor, and the bytes, by encoding a document whose every
 * section is full.
 */
class BackupCredentialTest {
  /**
   * The names a credential or an identity would carry. The comparison is on substrings, so a field
   * called `accessToken`, `accountName`, `viewer` or `clientSecret` fails the same check.
   */
  private val forbiddenWords =
    listOf(
      "token",
      "secret",
      "password",
      "credential",
      "authorization",
      "cookie",
      "account",
      "viewer",
    )

  @Test
  fun noFieldOfTheDocumentCouldHoldACredentialOrAnAccountName() {
    val fields = fieldNames(BackupDocument.serializer().descriptor)

    forbiddenWords.forEach { word ->
      assertFalse("A backup field is named like `$word`: $fields", fields.any { word in it })
    }
    // The walk reached the nested rows, so the check above covered the whole document, not its
    // root. A map's own two elements and an enum's constants come along; they are not fields.
    assertTrue(
      fields.toString(),
      "remoteid" in fields && "settings" in fields && "rate_limited" in fields,
    )
  }

  @Test
  fun aFullDocumentSerializesWithoutACredentialKeyOrValue() {
    val text = BackupCodec.encode(fullBackup())

    forbiddenWords.forEach { word ->
      assertFalse("The encoded backup contains `$word`", text.lowercase().contains(word))
    }
    credentialShapedValues.forEach { value ->
      assertFalse("The encoded backup contains `$value`", text.contains(value))
    }
  }

  @Test
  fun aPreferenceValueTravelsInTheSettingsSectionAndNowhereElse() {
    val document = fullBackup()
    val withPreference =
      document.copy(data = document.data.copy(settings = mapOf("appearance.preset" to "kept")))

    val text = BackupCodec.encode(withPreference)

    assertEquals(text, 1, Regex(Regex.escape("\"kept\"")).findAll(text).count())
  }

  /**
   * Every field name the document's shape reaches, lowercased: the root's, each row's, each nested
   * row's and each enum constant's. An enum's elements are its constants and a sealed parent's are
   * its cases, so the walk stops there: neither is a field, and an enum's element descriptor points
   * back at itself. A primitive has no elements, so an instant costs nothing.
   */
  private fun fieldNames(
    descriptor: SerialDescriptor,
    into: MutableSet<String> = mutableSetOf(),
  ): Set<String> {
    descriptor.elementNames.mapTo(into) { it.lowercase() }
    if (descriptor.kind == SerialKind.ENUM) return into
    descriptor.elementDescriptors.forEach { fieldNames(it, into) }
    return into
  }

  /**
   * The values a token store or a viewer call would hold. None of them has a field to travel in, so
   * a document that contains one is a document with a leak.
   */
  private val credentialShapedValues =
    listOf(
      "placeholder-access-token-value",
      "placeholder-refresh-token-value",
      "placeholder-client-secret-value",
      "placeholder-account-name",
    )
}
