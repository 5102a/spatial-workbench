package com.spatialworkbench.agentworkbench.media

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Android SAF bridge for MEDIA-01. Cancellation and denied/unreadable/unsupported selections
 * never open the document for reading and never mutate playback state.
 */
object LocalMediaPickerAndroid {
    fun pickerMimeTypes(): Array<String> = arrayOf("*/*")

    fun handleResult(context: Context, uri: Uri?): LocalMediaPickResult {
        if (uri == null) return LocalMediaPickResult.Cancelled
        val uriString = uri.toString().trim()
        if (!LocalMediaValidation.isContentUri(uriString)) {
            return LocalMediaPickResult.InvalidUri("Picker returned a non-content URI")
        }
        val resolver = context.contentResolver
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (security: SecurityException) {
            return LocalMediaPickResult.PermissionDenied(
                security.message ?: "Persistable read permission denied",
            )
        } catch (unsupported: UnsupportedOperationException) {
            return LocalMediaPickResult.PermissionDenied(
                unsupported.message ?: "Persistable read permission unsupported",
            )
        }
        val mimeType = runCatching { resolver.getType(uri) }.getOrNull()
        val displayName = queryDisplayName(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "Local Video"
        if (!LocalMediaValidation.isSupportedVideo(mimeType, displayName, uriString)) {
            releasePermissionQuietly(context, uri)
            return LocalMediaPickResult.UnsupportedFormat(mimeType, displayName)
        }
        try {
            val descriptor = resolver.openAssetFileDescriptor(uri, "r")
            if (descriptor == null) {
                releasePermissionQuietly(context, uri)
                return LocalMediaPickResult.UriUnreadable("Content resolver returned no descriptor")
            }
            descriptor.use { }
        } catch (security: SecurityException) {
            releasePermissionQuietly(context, uri)
            return LocalMediaPickResult.PermissionDenied(security.message ?: "Read permission denied")
        } catch (notFound: FileNotFoundException) {
            releasePermissionQuietly(context, uri)
            return LocalMediaPickResult.UriUnreadable(notFound.message ?: "Document not found")
        } catch (io: IOException) {
            releasePermissionQuietly(context, uri)
            return LocalMediaPickResult.UriUnreadable(io.message ?: "Document unreadable")
        } catch (illegal: IllegalArgumentException) {
            releasePermissionQuietly(context, uri)
            return LocalMediaPickResult.InvalidUri(illegal.message ?: "Invalid document URI")
        }
        return LocalMediaPickResult.Authorized(
            uri = uriString,
            displayName = displayName.ifBlank { "Local Video" },
            mimeType = mimeType,
        )
    }

    /**
     * Restore-time authorization check that inspects URI permissions only and never opens or
     * reads the document.
     */
    fun isLocalUriAuthorized(context: Context, uriString: String): Boolean {
        if (!LocalMediaValidation.isContentUri(uriString)) return false
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        val resolver = context.contentResolver
        val persisted = runCatching {
            resolver.persistedUriPermissions.any { permission ->
                permission.uri == uri && permission.isReadPermission
            }
        }.getOrDefault(false)
        if (persisted) return true
        val transient = runCatching {
            context.checkUriPermission(
                uri,
                Binder.getCallingPid(),
                Binder.getCallingUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.getOrNull()
        return transient == PackageManager.PERMISSION_GRANTED
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        }
    }.getOrNull()

    private fun releasePermissionQuietly(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}
