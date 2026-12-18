package com.ultimatepro.ui.common

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.ultimatepro.domain.model.canDo
import com.ultimatepro.ui.auth.AuthViewModel

/**
 * One export button for every report (same as web ExportChoice): a small menu with
 * "Download PDF" / "Download CSV"; onExport gets "pdf" or "csv".
 * Hidden without the "Export (PDF / CSV)" switch (export_data); the server refuses it too.
 * iconOnly = a small download icon for card headers and top bars.
 */
@Composable
fun ExportChoiceButton(
    onExport: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconOnly: Boolean = false,
    label: String = "Export",
    fillMaxWidth: Boolean = false,
) {
    val authVm: AuthViewModel = hiltViewModel()
    val perms by authVm.permissions.collectAsState()
    if (!canDo(perms, "export_data")) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        if (iconOnly) {
            IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Download, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            AppButton(onClick = { open = true }, label = label, leadingIcon = Icons.Default.Download,
                enabled = enabled, fillMaxWidth = fillMaxWidth)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Download PDF") },
                leadingIcon = { Icon(Icons.Default.PictureAsPdf, null) },
                onClick = { open = false; onExport("pdf") })
            DropdownMenuItem(text = { Text("Download CSV") },
                leadingIcon = { Icon(Icons.Default.Description, null) },
                onClick = { open = false; onExport("csv") })
        }
    }
}

/** Saves an export to Downloads as "<baseName>.<format>" with the right mime type. Returns the file name, or null. */
fun saveExportToDownloads(context: Context, bytes: ByteArray, baseName: String, format: String): String? = runCatching {
    val ext = if (format == "pdf") "pdf" else "csv"
    val file = "$baseName.$ext"
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, file)
        put(MediaStore.Downloads.MIME_TYPE, if (ext == "pdf") "application/pdf" else "text/csv")
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("no uri")
    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("no stream")
    values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
    context.contentResolver.update(uri, values, null, null)
    file
}.getOrNull()
