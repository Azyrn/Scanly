package com.skeler.scanely.core.pictures

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream

private const val PHONE_STORAGE = "com.android.externalstorage.documents"

/** The pictures of [document] in [tree], a folder the user has opened to the app. */
internal class PictureFolder(private val context: Context, private val tree: Uri, private val document: Uri) {
    private val resolver: ContentResolver = context.contentResolver
    private val treeId = DocumentsContract.getTreeDocumentId(tree)
    private val listed = HashMap<String, Map<String, String>>()

    /** Null when the folder does not have it. */
    fun open(path: List<String>): InputStream? = beside(path)?.let(::opened) ?: inside(path)?.let(::opened)

    /** Exactly where the document says, when both are in the phone's storage. */
    private fun beside(path: List<String>): String? =
        storageId(context, document)
            ?.takeIf { tree.authority == PHONE_STORAGE }
            ?.let { besideInStorage(it, path) }
            ?.takeIf { holdsInStorage(treeId, it) }

    /**
     * A file from another app does not say where it is, and Android does not open every folder: not Download, only one
     * in it. So the path is also looked for without its first steps, as `images/a.png` is `a.png` in `images`.
     */
    private fun inside(path: List<String>): String? {
        val steps = path.filter { it != ".." }
        return steps.indices.firstNotNullOfOrNull { from ->
            steps.drop(from).fold(treeId as String?) { folder, step -> folder?.let { children(it)[step] } }
        }
    }

    private fun opened(id: String): InputStream? = try {
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))
    } catch (ignored: java.io.IOException) {
        null
    } catch (ignored: SecurityException) {
        null
    } catch (ignored: IllegalArgumentException) {
        // What the storage says to an id that leads nowhere.
        null
    }

    /** The ids of what is in a folder, by name. */
    private fun children(folder: String): Map<String, String> = synchronized(listed) {
        listed.getOrPut(folder) { query(folder)?.use(::names).orEmpty() }
    }

    private fun query(folder: String): Cursor? = try {
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), COLUMNS, null, null, null)
    } catch (ignored: SecurityException) {
        null
    } catch (ignored: IllegalArgumentException) {
        null
    } catch (ignored: UnsupportedOperationException) {
        // A picture taken for a folder.
        null
    }

    private fun names(rows: Cursor): Map<String, String> = buildMap {
        while (rows.moveToNext()) put(rows.getString(0).orEmpty(), rows.getString(1).orEmpty())
    }

    companion object {
        private val COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_DOCUMENT_ID
        )

        /** A folder opened to the app before that holds [document]. */
        fun known(context: Context, document: Uri): Uri? {
            val id = storageId(context, document) ?: return null
            return context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission && it.uri.authority == PHONE_STORAGE }
                .map { it.uri }
                .filter(DocumentsContract::isTreeUri)
                .firstOrNull { holdsInStorage(DocumentsContract.getTreeDocumentId(it), id) }
        }

        private fun storageId(context: Context, document: Uri): String? =
            document.takeIf { it.authority == PHONE_STORAGE && DocumentsContract.isDocumentUri(context, it) }
                ?.let(DocumentsContract::getDocumentId)
    }
}
