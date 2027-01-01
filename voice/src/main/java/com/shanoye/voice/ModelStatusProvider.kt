package com.shanoye.voice

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri

/** Same-signature launcher can ask whether an APK without a bundled model is safe to install. */
class ModelStatusProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor? {
        if (uri.path != "/v1") return null
        val ctx = context ?: return null
        val ready = ModelDownloader.canReuse(ctx)
        return MatrixCursor(arrayOf("sherpaReady"), 1).apply { addRow(arrayOf(if (ready) 1 else 0)) }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
