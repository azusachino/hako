package com.azusachino.hako.settings.backup.auto

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.azusachino.hako.settings.backup.BACKUP_MIME_TYPE
import java.io.FileNotFoundException
import java.io.IOException

/**
 * AC-55: the folder the owner picked, as the worker needs it — write one file, list the files this
 * app wrote there, delete one of them, and nothing else.
 *
 * The interface exists so the worker's decisions are testable without a device: retention is a rule
 * about names ([namesBeyondNewest]), and a folder here is a small stand-in for the platform's
 * Storage Access Framework document provider. A lost permission surfaces as the platform's own
 * [SecurityException], which the worker turns into a failure with a reason rather than a crash.
 */
interface AutoBackupFolder {
  /** AC-55: write one document as [name] into the folder. */
  fun write(name: String, document: String)

  /**
   * AC-55: the files this app wrote in the folder, unread — the retention rule needs only names.
   */
  fun files(): List<AutoBackupFile>

  /** AC-55: delete one file this app wrote there. */
  fun delete(file: AutoBackupFile)
}

/**
 * AC-55: one file in the picked folder: the name retention orders by and the URI it is reached at.
 */
data class AutoBackupFile(val name: String, val uri: String)

/**
 * AC-55: the picked folder and the persisted permission that keeps it reachable after a restart.
 *
 * `ACTION_OPEN_DOCUMENT_TREE` grants access to the returned tree for the life of the process that
 * asked; [remember] takes the persisted grant, which is what lets a worker days later write into
 * the same folder. A refused grant — the platform says no — is answered with `null`, so the screen
 * says nothing changed instead of storing a folder every run would fail on.
 */
interface AutoBackupFolders {
  /**
   * AC-55: take the picked tree's persisted permission and return the URI to store, or `null` when
   * the platform refused it. [flags] is the result intent's flags, as the picker granted them.
   */
  fun remember(uri: Uri, flags: Int): String?

  /** AC-55: the stored folder, as the worker writes into it. */
  fun folder(uri: String): AutoBackupFolder
}

/**
 * The real folder handling. Sources:
 * <https://developer.android.com/training/data-storage/shared/documents-files#grant-access-directory>
 * for the tree and its persisted permission, and
 * <https://developer.android.com/training/data-storage/shared/documents-files#create-file> and
 * <https://developer.android.com/training/data-storage/shared/documents-files#delete-file> for the
 * two document operations.
 */
class AndroidAutoBackupFolders(private val context: Context) : AutoBackupFolders {
  override fun remember(uri: Uri, flags: Int): String? =
    try {
      context.contentResolver.takePersistableUriPermission(uri, flags and PERSISTED_FLAGS)
      uri.toString()
    } catch (e: SecurityException) {
      null
    }

  override fun folder(uri: String): AutoBackupFolder = DocumentTreeFolder(context, Uri.parse(uri))

  private companion object {
    /**
     * The two rights a folder a backup is written into needs, and the only two asked to persist.
     */
    const val PERSISTED_FLAGS: Int =
      Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
  }
}

/**
 * AC-55: one picked tree, read and written through [DocumentsContract]. Every call can throw
 * [SecurityException] once the grant is gone, and that is exactly what the worker reports.
 */
class DocumentTreeFolder(private val context: Context, private val tree: Uri) : AutoBackupFolder {
  private val resolver
    get() = context.contentResolver

  private val treeId: String
    get() = DocumentsContract.getTreeDocumentId(tree)

  override fun write(name: String, document: String) {
    val created =
      DocumentsContract.createDocument(
        resolver,
        DocumentsContract.buildDocumentUriUsingTree(tree, treeId),
        BACKUP_MIME_TYPE,
        name,
      ) ?: throw IOException("The folder refused a new file")
    resolver.openOutputStream(created)?.use { stream ->
      stream.write(document.toByteArray(Charsets.UTF_8))
      stream.flush()
    } ?: throw IOException("The new file could not be opened")
  }

  override fun files(): List<AutoBackupFile> {
    val found = mutableListOf<AutoBackupFile>()
    resolver.query(CHILDREN, COLUMNS, null, null, null)?.use { cursor ->
      while (cursor.moveToNext()) {
        val name = cursor.getString(NAME_COLUMN) ?: continue
        val id = cursor.getString(ID_COLUMN) ?: continue
        if (isAutoBackupName(name)) {
          found +=
            AutoBackupFile(
              name = name,
              uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
            )
        }
      }
    }
    return found
  }

  override fun delete(file: AutoBackupFile) {
    try {
      DocumentsContract.deleteDocument(resolver, Uri.parse(file.uri))
    } catch (e: FileNotFoundException) {
      // AC-55: the bound already holds for a file that is not there, and a failed run must not
      // become a crash because someone deleted it between the listing and this call.
    }
  }

  private val CHILDREN: Uri
    get() = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)

  private companion object {
    val COLUMNS =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      )
    const val ID_COLUMN = 0
    const val NAME_COLUMN = 1
  }
}
