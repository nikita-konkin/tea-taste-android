package ru.teaform.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import ru.teaform.app.R
import ru.teaform.app.data.PhotoManager
import ru.teaform.app.data.PhotoSyncStatus
import ru.teaform.app.data.SessionPhotoRow
import java.io.File

internal data class PhotoSlotDisplay(
    val kind: String,
    val labelRes: Int,
    val model: Any?,
    val pendingUpload: Boolean = false,
)

private val photoSlots = listOf(
    "dry" to R.string.photo_dry,
    "liquor" to R.string.photo_liquor,
    "wet" to R.string.photo_wet,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoSlotStrip(
    photos: List<SessionPhotoRow>,
    resolveUrl: (String) -> String,
    editable: Boolean,
    sessionId: String = "",
    onPicked: ((kind: String, file: File) -> Unit)? = null,
    onRemove: ((kind: String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val byKind = remember(photos) { photos.associateBy { it.kind } }
    var activeKind by remember { mutableStateOf<String?>(null) }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    var lightboxSlot by remember { mutableStateOf<PhotoSlotDisplay?>(null) }
    var pickerError by remember { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        val kind = activeKind ?: return@rememberLauncherForActivityResult
        activeKind = null
        if (uri != null && onPicked != null) {
            scope.launch {
                runCatching { PhotoManager.importAndDownscale(context, uri, sessionId, kind) }
                    .onSuccess { onPicked(kind, it) }
                    .onFailure { pickerError = it.message }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val kind = activeKind
        val captured = cameraFile
        activeKind = null
        cameraFile = null
        if (saved && kind != null && captured != null && onPicked != null) {
            scope.launch {
                runCatching {
                    val uri = Uri.fromFile(captured)
                    val processed = PhotoManager.importAndDownscale(context, uri, sessionId, kind)
                    captured.delete()
                    processed
                }
                    .onSuccess { onPicked(kind, it) }
                    .onFailure { pickerError = it.message }
            }
        } else {
            captured?.delete()
        }
    }

    val slots = remember(byKind, resolveUrl) {
        photoSlots.map { (kind, labelRes) ->
            val row = byKind[kind]
            val local = row?.localPath?.let(::File)?.takeIf(File::isFile)
            val remote = (row?.thumbUrl ?: row?.remoteUrl)?.let(resolveUrl)
            PhotoSlotDisplay(
                kind = kind,
                labelRes = labelRes,
                model = local ?: remote,
                pendingUpload = row?.status == PhotoSyncStatus.PENDING_UPLOAD,
            )
        }
    }

    if (!editable && slots.all { it.model == null }) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ErrorText(pickerError)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = 3,
        ) {
            slots.forEach { slot ->
                if (!editable && slot.model == null) return@forEach
                Surface(
                    modifier = Modifier
                        .widthIn(min = 92.dp, max = 160.dp)
                        .weight(1f)
                        .aspectRatio(0.95f)
                        .testTag("photoSlot-${slot.kind}")
                        .clip(MaterialTheme.shapes.medium)
                        .clickable {
                            if (slot.model != null) {
                                val fullModel = byKind[slot.kind]?.localPath?.let(::File)?.takeIf(File::isFile)
                                    ?: byKind[slot.kind]?.remoteUrl?.let(resolveUrl)
                                    ?: slot.model
                                lightboxSlot = slot.copy(model = fullModel)
                            } else if (editable) {
                                activeKind = slot.kind
                            }
                        },
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        if (slot.model != null) {
                            AsyncImage(
                                model = ImageRequest.Builder(context).data(slot.model).crossfade(true).build(),
                                contentDescription = stringResource(slot.labelRes),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (slot.pendingUpload) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.CloudUpload,
                                        contentDescription = stringResource(R.string.photo_uploading),
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(4.dp).size(16.dp),
                                    )
                                }
                            }
                            Surface(
                                color = Color.Black.copy(alpha = 0.56f),
                                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(slot.labelRes),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.AddAPhoto,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp),
                                )
                                Text(
                                    stringResource(slot.labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (activeKind != null && editable) {
        val kind = activeKind!!
        AlertDialog(
            onDismissRequest = { activeKind = null },
            title = { Text(stringResource(photoSlots.first { it.first == kind }.second)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text(stringResource(R.string.photo_pick)) }
                    TextButton(onClick = {
                        runCatching { PhotoManager.createCameraUri(context) }
                            .onSuccess { (uri, file) ->
                                cameraFile = file
                                cameraLauncher.launch(uri)
                            }
                            .onFailure {
                                pickerError = it.message
                                activeKind = null
                            }
                    }) { Text(stringResource(R.string.photo_take)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { activeKind = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    lightboxSlot?.let { slot ->
        PhotoLightbox(
            model = slot.model,
            title = stringResource(slot.labelRes),
            onClose = { lightboxSlot = null },
            onReplace = if (editable) {
                {
                    lightboxSlot = null
                    activeKind = slot.kind
                }
            } else null,
            onRemove = if (editable && onRemove != null) {
                {
                    lightboxSlot = null
                    onRemove(slot.kind)
                }
            } else null,
        )
    }
}

@Composable
internal fun PhotoLightbox(
    model: Any?,
    title: String,
    onClose: () -> Unit,
    onReplace: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        scale = nextScale
                        offset = if (nextScale == 1f) Offset.Zero else offset + pan
                    }
                },
        ) {
            AsyncImage(
                model = model,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                Row {
                    if (onReplace != null) {
                        TextButton(onClick = onReplace) {
                            Text(stringResource(R.string.photo_pick), color = Color.White)
                        }
                    }
                    if (onRemove != null) {
                        IconButton(onClick = onRemove) {
                            Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.photo_remove), tint = Color.White)
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cancel), tint = Color.White)
                    }
                }
            }
        }
    }
}
