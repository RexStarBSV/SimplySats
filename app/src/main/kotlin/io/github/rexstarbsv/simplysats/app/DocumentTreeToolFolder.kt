// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.rexstarbsv.simplysats.core.backup.DecryptTool
import io.github.rexstarbsv.simplysats.core.backup.ToolFolder

/**
 * The `simplysats-decrypt` folder inside a folder the user picked with the system tree picker. It creates the folder on
 * the first write, remembers every document it made, reads each back through its own address and can delete them all.
 */
class DocumentTreeToolFolder(context: Context, private val tree: Uri) : ToolFolder {
    private val resolver = context.contentResolver
    private var folder: Uri? = null
    private val made = LinkedHashMap<String, Uri>()

    private fun folderUri(): Uri? {
        folder?.let { return it }
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, DecryptTool.FOLDER)
            ?.also { folder = it }
    }

    override fun write(name: String, bytes: ByteArray): Boolean {
        val dir = folderUri() ?: return false
        val doc = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", name) ?: return false
        made[name] = doc
        val out = resolver.openOutputStream(doc, "wt") ?: return false
        out.use { it.write(bytes); it.flush() }
        return true
    }

    override fun read(name: String): ByteArray? {
        val doc = made[name] ?: return null
        return resolver.openInputStream(doc)?.use { it.readBytes() }
    }

    override fun deleteAll() {
        for (doc in made.values) delete(doc)
        folder?.let { delete(it) }
        made.clear()
        folder = null
    }

    private fun delete(uri: Uri) {
        try { DocumentsContract.deleteDocument(resolver, uri) } catch (e: Exception) { /* the user can delete it */ }
    }

    companion object {
        /** A bundled file of the tool by name, or null. */
        fun asset(context: Context, name: String): ByteArray? = try {
            context.assets.open(DecryptTool.ASSET_DIR + "/" + name).use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }
}
