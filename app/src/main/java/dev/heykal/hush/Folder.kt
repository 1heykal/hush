package dev.heykal.hush

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The Hush folder (e.g. Download/Hush), granted once by the user in Settings.
 * Hush watches it for two things, both fully local:
 *  - suggestions.json newer than the imported copy -> picks update silently
 */
object Folder {
    private const val PREFS = "hush_folder"
    private const val KEY_URI = "tree_uri"
    private const val KEY_SUGGESTIONS_AT = "suggestions_at"

    var lastSyncNote by mutableStateOf<String?>(null)
        private set

    fun granted(ctx: Context): Uri? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_URI, null)
            ?.let(Uri::parse)
            ?.takeIf { uri -> ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } }

    fun grant(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URI, uri.toString()).apply()
    }

    fun folderName(ctx: Context): String? {
        val uri = granted(ctx) ?: return null
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        return docId.substringAfterLast('/').substringAfterLast(':').ifEmpty { "Hush folder" }
    }

    private data class Entry(val name: String, val uri: Uri, val modified: Long)

    private fun entries(ctx: Context): List<Entry> {
        val tree = granted(ctx) ?: return emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree),
        )
        val out = mutableListOf<Entry>()
        runCatching {
            ctx.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    out += Entry(
                        name,
                        DocumentsContract.buildDocumentUriUsingTree(tree, id),
                        if (c.isNull(2)) 0L else c.getLong(2),
                    )
                }
            }
        }
        return out
    }

    /** Scan the folder; import newer suggestions, note a newer APK. Safe to call often. */
    fun sync(ctx: Context) {
        val list = entries(ctx)
        if (list.isEmpty()) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        list.firstOrNull { it.name.equals(Daily.FILE, ignoreCase = true) }?.let { e ->
            if (e.modified > prefs.getLong(KEY_SUGGESTIONS_AT, 0L)) {
                val text = runCatching {
                    ctx.contentResolver.openInputStream(e.uri)?.bufferedReader()?.readText()
                }.getOrNull()
                if (text != null && Daily.import(ctx, text) > 0) {
                    prefs.edit().putLong(KEY_SUGGESTIONS_AT, e.modified).apply()
                    lastSyncNote = "Suggestions updated from your Hush folder"
                }
            }
        }

    }


}
