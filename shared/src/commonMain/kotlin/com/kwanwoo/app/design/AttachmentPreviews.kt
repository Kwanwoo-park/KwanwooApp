package com.kwanwoo.app.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.storage.PhotoAttachment

@Composable
internal fun AttachmentPreviews(photos: List<PhotoAttachment>, enabled: Boolean, onRemove: (PhotoAttachment) -> Unit) {
    if (photos.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(photos, key = { it.filename }) { photo ->
            Box {
                AsyncImage(
                    model = "file://${photo.path}",
                    contentDescription = "첨부 사진",
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop,
                )
                if (enabled) Surface(
                    modifier = Modifier.align(Alignment.TopEnd),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    IconButton(onClick = { onRemove(photo) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.Close, "첨부 사진 삭제", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
