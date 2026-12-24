package hu.xtn.nova.ui.conversation

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.PollOption
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/** Everything that can be sent besides text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentSheet(
    isGroup: Boolean,
    /** Photos and videos, which are made smaller. */
    onPicked: (List<Uri>, caption: String) -> Unit,
    /** What is to be sent as it is. */
    onFiles: (List<Uri>) -> Unit,
    onContent: (MessageContent) -> Unit,
    onVideoNote: () -> Unit,
    onError: (message: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pictures by remember { mutableStateOf(emptyList<Uri>()) }
    var isMakingPoll by remember { mutableStateOf(false) }
    var captured by rememberSaveable { mutableStateOf<Uri?>(null) }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { pictures = it }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) onFiles(it)
        onDismiss()
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { if (it) pictures = listOfNotNull(captured) }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { if (it) pictures = listOfNotNull(captured) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.all { granted -> granted }) onVideoNote()
        onDismiss()
    }
    val photoPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) photo.launch(context.captureTarget("jpg").also { uri -> captured = uri })
    }
    val videoPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) video.launch(context.captureTarget("mp4").also { uri -> captured = uri })
    }
    val contact = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let(context::readContact)?.let(onContent)
        onDismiss()
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        scope.launch {
            val place = if (granted.values.any { it }) context.currentLocation() else null
            if (place == null) onError(R.string.no_location) else onContent(MessageContent.Location(place.latitude, place.longitude))
            onDismiss()
        }
    }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            SheetRow(Icons.Outlined.PhotoLibrary, stringResource(R.string.gallery)) {
                gallery.launch(PickVisualMediaRequest(ImageAndVideo))
            }
            SheetRow(Icons.Outlined.PhotoCamera, stringResource(R.string.take_photo)) { photoPermission.launch(Manifest.permission.CAMERA) }
            SheetRow(Icons.Outlined.Videocam, stringResource(R.string.record_video)) { videoPermission.launch(Manifest.permission.CAMERA) }
            SheetRow(Icons.Outlined.RadioButtonChecked, stringResource(R.string.video_note)) {
                camera.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            }
            SheetRow(Icons.AutoMirrored.Outlined.InsertDriveFile, stringResource(R.string.file)) { documents.launch(arrayOf("*/*")) }
            SheetRow(Icons.Outlined.Place, stringResource(R.string.location)) {
                location.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            SheetRow(Icons.Outlined.Person, stringResource(R.string.contact)) {
                contact.launch(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI))
            }
            if (isGroup) SheetRow(Icons.Outlined.BarChart, stringResource(R.string.poll)) { isMakingPoll = true }
        }
    }
    if (pictures.isNotEmpty()) CaptionDialog(pictures, onSend = { onPicked(pictures, it); onDismiss() }, onDismiss)
    if (isMakingPoll) PollDialog(onSend = { onContent(it); onDismiss() }, onDismiss)
}

/** Shows what is about to be sent, and asks for a caption. */
@Composable
fun CaptionDialog(uris: List<Uri>, onSend: (caption: String) -> Unit, onDismiss: () -> Unit) {
    var caption by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(uris) { uri ->
                        AsyncImage(
                            uri,
                            null,
                            (if (uris.size == 1) Modifier.sizeIn(maxWidth = 280.dp, maxHeight = 300.dp) else Modifier.size(140.dp)).clip(MaterialTheme.shapes.small),
                            contentScale = if (uris.size == 1) ContentScale.Fit else ContentScale.Crop,
                        )
                    }
                }
                OutlinedTextField(
                    caption,
                    { caption = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.caption)) },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
        },
        confirmButton = { TextButton({ onSend(caption.trim()) }) { Text(stringResource(R.string.send)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PollDialog(onSend: (MessageContent.Poll) -> Unit, onDismiss: () -> Unit) {
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    var allowsMultiple by remember { mutableStateOf(false) }
    val filled = options.map(String::trim).filter(String::isNotEmpty)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.poll)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(question, { question = it }, label = { Text(stringResource(R.string.question)) })
                options.forEachIndexed { index, option ->
                    OutlinedTextField(
                        option,
                        {
                            options[index] = it
                            if (index == options.lastIndex && it.isNotEmpty() && options.size < MAX_POLL_OPTIONS) options += ""
                        },
                        label = { Text(stringResource(R.string.option_number, index + 1)) },
                        singleLine = true,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allowsMultiple, { allowsMultiple = it })
                    Text(stringResource(R.string.multiple_answers))
                }
            }
        },
        confirmButton = {
            TextButton(
                { onSend(MessageContent.Poll(question.trim(), filled.map { PollOption(it, token = 0) }, allowsMultiple)) },
                enabled = question.isNotBlank() && filled.size >= 2,
            ) { Text(stringResource(R.string.send)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val MAX_POLL_OPTIONS = 10

/** A new file the camera app may write to. */
private fun Context.captureTarget(extension: String): Uri {
    val file = File(cacheDir, "shared").apply { mkdirs() }.resolve("camera-${System.currentTimeMillis()}.$extension")
    return FileProvider.getUriForFile(this, "$packageName.files", file)
}

private fun Context.readContact(uri: Uri): MessageContent.SharedContact? =
    contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NORMALIZED_NUMBER, Phone.NUMBER), null, null, null)?.use {
        if (it.moveToFirst()) MessageContent.SharedContact(it.getString(0).orEmpty(), it.getString(1) ?: it.getString(2).orEmpty()) else null
    }

@SuppressLint("MissingPermission", "InlinedApi") // asked for right before; older phones just lack the fused provider
private suspend fun Context.currentLocation(): Location? {
    val manager = getSystemService(LocationManager::class.java)
    val providers = manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
    val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull(providers::contains) ?: return null
    val fresh = withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(this@currentLocation)) { continuation.resume(it) }
        }
    }
    return fresh ?: providers.mapNotNull(manager::getLastKnownLocation).maxByOrNull { it.time }
}
