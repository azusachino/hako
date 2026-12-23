package com.azusachino.hako.data

import com.azusachino.hako.core.model.TrackerId
import java.io.File
import java.nio.file.Files
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * AC-4's other half: the token directory is excluded from backup by both rule files Android reads,
 * and the manifest points at them. The rules are read from source rather than from the packaged
 * resource so the assertion names the exact file a reviewer can open. Source:
 * <https://developer.android.com/identity/data/autobackup#include-exclude-android-12>.
 */
class BackupRulesTest {
  private val tokenPath = "${TokenStore.DIR_NAME}/"

  private fun moduleFile(path: String): File = File(path).takeIf { it.isFile } ?: File("app/$path")

  private fun parse(path: String): Element {
    val file = moduleFile(path)
    assertTrue("Missing $path", file.isFile)
    return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
  }

  private fun excludes(root: Element, section: String?, domain: String?) =
    root.find(section, "exclude", domain)

  @Test
  fun tokensAreExcludedFromCloudBackupAndDeviceTransfer() {
    val rules = parse("src/main/res/xml/data_extraction_rules.xml")

    assertEquals("data-extraction-rules", rules.tagName)
    assertNotNull(
      "cloud-backup must exclude the token directory",
      excludes(rules, "cloud-backup", "file"),
    )
    assertNotNull(
      "device-transfer must exclude the token directory",
      excludes(rules, "device-transfer", "file"),
    )
  }

  @Test
  fun theOlderBackupRuleFileExcludesTheTokensToo() {
    val rules = parse("src/main/res/xml/backup_rules.xml")

    assertEquals("full-backup-content", rules.tagName)
    assertNotNull(excludes(rules, null, "file"))
  }

  @Test
  fun theManifestPointsAtBothRuleFiles() {
    val manifest = moduleFile("src/main/AndroidManifest.xml").readText()

    assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
    assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
  }

  /** AC-83: Hardcover's refresh token grant lives inside the backup-excluded `tokens/` dir. */
  @Test
  fun hardcoverGrantLivesInsideTheExcludedTokenDirectory() {
    val tempRoot = Files.createTempDirectory("hako-backup-rules").toFile()
    try {
      val tokenDir = File(tempRoot, TokenStore.DIR_NAME)
      val store = TokenStore(tokenDir)
      store.save(TrackerId.HARDCOVER, "hc_at_test")
      store.saveGrant(TrackerId.HARDCOVER, TokenGrant("hc_rt_test", Instant.EPOCH))
      assertTrue(File(tokenDir, "hardcover").isFile)
      assertTrue(File(tokenDir, "hardcover.grant").isFile)
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  /** The `exclude` element for [domain] (and [section], when given) whose path is the token one. */
  private fun Element.find(section: String?, tag: String, domain: String?): Element? {
    val scopes =
      if (section == null) listOf(this)
      else
        childElements(this, section).ifEmpty {
          return null
        }
    return scopes
      .flatMap { childElements(it, tag) }
      .firstOrNull { element ->
        element.getAttribute("domain") == domain && element.getAttribute("path") == tokenPath
      }
  }

  private fun childElements(parent: Element, tag: String): List<Element> {
    val nodes = parent.getElementsByTagName(tag)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
  }
}
