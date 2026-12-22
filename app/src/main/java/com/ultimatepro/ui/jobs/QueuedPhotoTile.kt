package com.ultimatepro.ui.jobs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ultimatepro.data.photos.PendingPhoto
import com.ultimatepro.data.photos.PhotoUploadQueue

/**
 * A job photo kept on the phone and not on the server yet (David 2026-12-22). Shown from the phone's
 * copy right away; uploads by itself. If the server refused it, it says so with Retry / Remove.
 */
@Composable
fun QueuedPhotoTile(p: PendingPhoto) {
    val ctx = LocalContext.current
    var confirmRemove by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().aspectRatio(1f).testTag("queued_photo")) {
        AsyncImage(model = p.file, contentDescription = null,
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
        if (p.failed == null) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.30f), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    Text("Uploading", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        } else {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color(0xE6B3261E), RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)).padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Not uploaded: ${p.failed}", color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { PhotoUploadQueue.retry(ctx, p.id) }) { Text("Retry", color = Color.White) }
                    TextButton(onClick = { confirmRemove = true }) { Text("Remove", color = Color.White) }
                }
            }
        }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remove this photo?") },
        text = { Text("It is not on the job yet. Removing it deletes the app's copy.") },
        confirmButton = { TextButton(onClick = { confirmRemove = false; PhotoUploadQueue.remove(ctx, p.id) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
    )
}
