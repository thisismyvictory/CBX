package com.cbx.reader.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import java.util.Locale

class FolderAccessException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

data class DiscoveredFolder(
    val name: String,
    val parentRelativePath: String,
    val fullRelativePath: String,
    val uri: Uri
)

data class DiscoveredComicFile(
    val uri: Uri,
    val name: String,
    val relativePath: String
)

data class SafScanResult(
    val rootName: String,
    val folders: List<DiscoveredFolder>,
    val files: List<DiscoveredComicFile>
)

/**
 * Traverses a Storage Access Framework (SAF) directory tree recursively using
 * [DocumentsContract] queries for fast discovery of subfolders and comic archives.
 */
class SafLibraryScanner(
    private val context: Context
) {
    companion object {
        private const val SCAN_TAG = "CBX_SCAN"
        private val SUPPORTED_EXTENSIONS = setOf("cbz", "cbr", "zip", "rar")
    }

    fun scanTree(treeUri: Uri): SafScanResult {
        val rootDoc = try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (e: SecurityException) {
            throw FolderAccessException("Se perdió el permiso de acceso a la carpeta seleccionada.", e)
        } catch (e: IllegalArgumentException) {
            throw FolderAccessException("La carpeta seleccionada ya no es válida.", e)
        }

        if (rootDoc == null || !rootDoc.exists() || !rootDoc.isDirectory) {
            Log.e(SCAN_TAG, "Carpeta inaccesible o eliminada para treeUri=$treeUri")
            throw FolderAccessException(
                "No se pudo acceder a la carpeta seleccionada. Es posible que se haya revocado el permiso o movido la carpeta."
            )
        }

        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: IllegalArgumentException) {
            throw FolderAccessException("La URI de la carpeta ya no es válida.", e)
        }

        val rootName = rootDoc.name?.takeIf { it.isNotBlank() } ?: "Comics"
        val folders = mutableListOf<DiscoveredFolder>()
        val files = mutableListOf<DiscoveredComicFile>()
        val visitedDocIds = hashSetOf(rootDocId)

        scanTreeWithDocumentsContract(
            treeUri = treeUri,
            parentDocId = rootDocId,
            currentRelativePath = "",
            visitedDocIds = visitedDocIds,
            outFolders = folders,
            outFiles = files,
            isRoot = true
        )

        return SafScanResult(
            rootName = rootName,
            folders = folders,
            files = files
        )
    }

    private fun scanTreeWithDocumentsContract(
        treeUri: Uri,
        parentDocId: String,
        currentRelativePath: String,
        visitedDocIds: MutableSet<String>,
        outFolders: MutableList<DiscoveredFolder>,
        outFiles: MutableList<DiscoveredComicFile>,
        isRoot: Boolean = false
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        val cursor = try {
            context.contentResolver.query(childrenUri, projection, null, null, null)
        } catch (e: SecurityException) {
            throw FolderAccessException("Se perdió el permiso de acceso a la carpeta seleccionada.", e)
        } catch (e: IllegalArgumentException) {
            if (isRoot) {
                throw FolderAccessException("La carpeta seleccionada ya no es accesible.", e)
            }
            Log.w(SCAN_TAG, "Subcarpeta inaccesible ($currentRelativePath): ${e.message}")
            return
        } catch (e: Exception) {
            if (isRoot) {
                throw FolderAccessException("No se pudo leer la carpeta seleccionada.", e)
            }
            Log.e(SCAN_TAG, "Error consultando subcarpeta $currentRelativePath", e)
            return
        }

        if (cursor == null) {
            if (isRoot) {
                throw FolderAccessException("No se obtuvo respuesta al leer la carpeta seleccionada.")
            }
            return
        }

        cursor.use { c ->
            val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idCol < 0 || nameCol < 0 || mimeCol < 0) return

            while (c.moveToNext()) {
                val docId = c.getString(idCol) ?: continue
                val fileName = c.getString(nameCol) ?: continue
                val mimeType = c.getString(mimeCol) ?: ""

                if (fileName.isBlank()) continue

                if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (fileName.startsWith(".") || !visitedDocIds.add(docId)) {
                        continue
                    }
                    val nextPath = if (currentRelativePath.isEmpty()) {
                        fileName
                    } else {
                        "$currentRelativePath/$fileName"
                    }
                    val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    outFolders.add(
                        DiscoveredFolder(
                            name = fileName,
                            parentRelativePath = currentRelativePath,
                            fullRelativePath = nextPath,
                            uri = dirUri
                        )
                    )
                    scanTreeWithDocumentsContract(
                        treeUri = treeUri,
                        parentDocId = docId,
                        currentRelativePath = nextPath,
                        visitedDocIds = visitedDocIds,
                        outFolders = outFolders,
                        outFiles = outFiles,
                        isRoot = false
                    )
                } else {
                    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (extension in SUPPORTED_EXTENSIONS) {
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        outFiles.add(
                            DiscoveredComicFile(
                                uri = fileUri,
                                name = fileName,
                                relativePath = currentRelativePath
                            )
                        )
                    }
                }
            }
        }
    }
}
