package hu.xtn.nova.ui.calls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.call.Call
import hu.xtn.nova.call.CallEnd
import hu.xtn.nova.call.CallPerson
import hu.xtn.nova.call.CallPhase
import hu.xtn.nova.call.CallQuality
import hu.xtn.nova.call.CallState
import hu.xtn.nova.call.GroupCall
import hu.xtn.nova.call.SoundOutput
import hu.xtn.nova.data.Contact
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.chats.photo
import hu.xtn.nova.ui.chats.title
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.formatDuration
import hu.xtn.nova.ui.people.PersonRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import org.webrtc.VideoTrack

@Composable
fun CallScreen(call: Call, isSmall: Boolean, onAnswer: (withVideo: Boolean) -> Unit, onCamera: (isOn: Boolean) -> Unit, onLeave: () -> Unit) {
    val state by call.state.collectAsStateWithLifecycle()
    val session = LocalSession.current
    val summary by remember(call) { session.database.chats().observeSummaries().map { all -> all.find { it.chat.id == call.chatId } } }
        .collectAsStateWithLifecycle(null)
    val title = summary?.title().orEmpty()
    val video = state.people.singleOrNull()?.video ?: state.people.firstOrNull { it.video != null && isSmall }?.video
    val isGrid = call.isGroup && state.phase in setOf(CallPhase.CONNECTED, CallPhase.RECONNECTING) && !isSmall
    var showsControls by remember { mutableStateOf(true) }
    val hidesControls = video != null && state.phase == CallPhase.CONNECTED
    var isSwapped by remember { mutableStateOf(false) }
    LaunchedEffect(showsControls, hidesControls) {
        if (hidesControls && showsControls) {
            delay(5_000)
            showsControls = false
        }
    }

    BackHandler(onBack = onLeave)
    Box(
        Modifier.fillMaxSize().background(Color(0xFF111113))
            .clickable(remember { MutableInteractionSource() }, indication = null) { showsControls = !showsControls },
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            val egl = call.eglContext
            // The first one fills the screen, the second one is small.
            val pictures = listOfNotNull(video?.let { Picture(it, isMirrored = false) }, state.camera?.let { Picture(it.track, it.isFront) })
                .let { if (isSwapped && !isSmall) it.reversed() else it }
            when {
                isGrid -> PeopleGrid(call, state)
                pictures.isNotEmpty() && egl != null -> Video(pictures.first().track, egl, Modifier.fillMaxSize(), pictures.first().isMirrored)
                else -> Avatar(title, summary?.photo, Modifier.align(Alignment.Center), size = if (isSmall) 64.dp else 144.dp, isGroup = call.isGroup)
            }
            if (isSmall) return@CompositionLocalProvider
            val isBare = hidesControls && !showsControls
            if (pictures.size > 1 && egl != null && !isGrid) {
                val margins = if (isBare) PaddingValues(16.dp) else PaddingValues(start = 16.dp, top = 84.dp, end = 16.dp, bottom = 124.dp)
                CornerVideo(margins, onClick = { isSwapped = !isSwapped }) { Video(pictures[1].track, egl, it, pictures[1].isMirrored) }
            }
            if (!isBare) {
                val quality = state.quality.takeIf { state.phase == CallPhase.CONNECTED }
                TopLine(title, statusOf(state), quality, onLeave) { if (call is GroupCall && state.phase == CallPhase.CONNECTED) InviteButton(call, state) }
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000)))).safeDrawingPadding().padding(vertical = 28.dp),
                ) {
                    when (state.phase) {
                        CallPhase.RINGING -> AnswerButtons(call.isVideo, onDecline = session.calls::decline, onAnswer)
                        CallPhase.ENDED -> Unit
                        else -> Controls(call, state, onCamera)
                    }
                }
            }
        }
    }
}

private class Picture(val track: VideoTrack, val isMirrored: Boolean)

@Composable
private fun TopLine(title: String, status: String, quality: CallQuality?, onLeave: () -> Unit, action: @Composable () -> Unit) = Box(
    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent))).safeDrawingPadding().padding(8.dp),
) {
    IconButton(onLeave) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.minimize)) }
    Column(Modifier.align(Alignment.TopCenter).padding(horizontal = 56.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(status, style = MaterialTheme.typography.bodyMedium, color = Color(0xCCFFFFFF), textAlign = TextAlign.Center)
        if (quality != null) QualityLine(quality)
    }
    Box(Modifier.align(Alignment.TopEnd)) { action() }
}

@Composable
private fun QualityLine(quality: CallQuality) {
    val level = stringResource(
        when (quality.level) {
            CallQuality.Level.EXCELLENT -> R.string.quality_excellent
            CallQuality.Level.GOOD -> R.string.quality_good
            CallQuality.Level.FAIR -> R.string.quality_fair
            CallQuality.Level.POOR -> R.string.quality_poor
        },
    )
    Text(
        stringResource(R.string.call_quality, quality.roundTripMs, level),
        style = MaterialTheme.typography.labelMedium,
        color = if (quality.level == CallQuality.Level.POOR) Color(0xFFFF8A80) else Color(0x99FFFFFF),
    )
}

/** The state of the call in words, or how long it has been going on. */
@Composable
fun statusOf(state: CallState): String {
    val connectedAt = state.connectedAt
    if (state.phase == CallPhase.CONNECTED && connectedAt != null) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(connectedAt) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000 - (now - connectedAt).mod(1_000L))
            }
        }
        return formatDuration((now - connectedAt).coerceAtLeast(0))
    }
    return stringResource(
        when (state.phase) {
            CallPhase.RINGING -> R.string.incoming_call
            CallPhase.CALLING -> R.string.calling
            CallPhase.CONNECTING, CallPhase.CONNECTED -> R.string.connecting
            CallPhase.RECONNECTING -> R.string.reconnecting
            CallPhase.ENDED -> when (state.end) {
                CallEnd.NO_ANSWER -> R.string.no_answer
                CallEnd.DECLINED -> R.string.declined
                CallEnd.BUSY -> R.string.busy
                CallEnd.UNREACHABLE, CallEnd.FORBIDDEN -> R.string.unreachable
                CallEnd.ON_ANOTHER_DEVICE -> R.string.on_another_device
                CallEnd.FAILED -> R.string.call_failed
                CallEnd.HUNG_UP, null -> R.string.call_ended
            }
        },
    )
}

@Composable
private fun PeopleGrid(call: Call, state: CallState) {
    val session = LocalSession.current
    val found by remember(call) { session.database.contacts().observeMembers(call.chatId) }.collectAsStateWithLifecycle(emptyList())
    val members = found.associateBy { it.memberId }
    val self by remember { session.database.contacts().observe(session.account.memberId) }.collectAsStateWithLifecycle(null)
    val tiles = state.people.size + 1
    val columns = if (tiles <= 2) 1 else 2
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 8.dp, end = 8.dp, top = 72.dp, bottom = 132.dp), Arrangement.spacedBy(8.dp)) {
        val people: List<CallPerson?> = state.people + null // the last one is this device
        for (row in people.chunked(columns)) Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (person in row) {
                val modifier = Modifier.weight(1f).fillMaxSize()
                if (person == null) {
                    PersonTile(
                        CallPerson(session.account.memberId, isMicrophoneOn = state.isMicrophoneOn, video = state.camera?.track),
                        stringResource(R.string.you), photoOf(self?.photoId), call, modifier, isMirrored = state.camera?.isFront == true,
                    )
                } else {
                    val member = members[person.memberId]
                    PersonTile(person, member?.name ?: stringResource(R.string.unknown_person), photoOf(member?.photoId), call, modifier)
                }
            }
        }
    }
}

private fun photoOf(id: String?): ViberPhoto? = id?.ifEmpty { null }?.let(::ViberPhoto)

@Composable
private fun PersonTile(person: CallPerson, name: String, photo: ViberPhoto?, call: Call, modifier: Modifier, isMirrored: Boolean = false) {
    val shape = RoundedCornerShape(18.dp)
    val egl = call.eglContext
    Box(
        modifier.clip(shape).background(Color(0xFF232326))
            .then(if (person.isSpeaking) Modifier.border(2.dp, MaterialTheme.colorScheme.tertiary, shape) else Modifier),
        Alignment.Center,
    ) {
        val video = person.video
        if (video != null && egl != null) Video(video, egl, Modifier.fillMaxSize(), isMirrored) else Avatar(name, photo, size = 72.dp)
        val status = when (person.presence) {
            CallPerson.Presence.INVITED -> R.string.calling
            CallPerson.Presence.CONNECTING -> R.string.connecting
            CallPerson.Presence.ON_HOLD -> R.string.on_hold
            CallPerson.Presence.BUSY -> R.string.busy
            CallPerson.Presence.DECLINED -> R.string.declined
            CallPerson.Presence.UNREACHABLE -> R.string.unreachable
            CallPerson.Presence.HERE, CallPerson.Presence.LEFT -> null
        }
        Row(
            Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color(0x80000000), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            if (!person.isMicrophoneOn && status == null) Icon(Icons.Rounded.MicOff, stringResource(R.string.muted), Modifier.size(14.dp))
            Text(
                listOfNotNull(name, status?.let { stringResource(it) }).joinToString("  ·  "),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AnswerButtons(isVideo: Boolean, onDecline: () -> Unit, onAnswer: (withVideo: Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), Arrangement.SpaceEvenly) {
        LabeledButton(Icons.Rounded.CallEnd, stringResource(R.string.decline), END, onClick = onDecline)
        if (isVideo) LabeledButton(Icons.Rounded.Videocam, stringResource(R.string.answer), ANSWER) { onAnswer(true) }
        LabeledButton(Icons.Rounded.Call, stringResource(if (isVideo) R.string.voice_only else R.string.answer), if (isVideo) IDLE else ANSWER) { onAnswer(false) }
    }

@Composable
private fun LabeledButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RoundButton(icon, null, color, size = 72, onClick = onClick)
        Text(label, style = MaterialTheme.typography.labelLarge)
    }

@Composable
private fun Controls(call: Call, state: CallState, onCamera: (isOn: Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        SoundButton()
        val hasCamera = state.camera != null
        RoundButton(
            if (hasCamera) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
            stringResource(R.string.camera), if (hasCamera) ACTIVE else IDLE,
        ) { onCamera(!hasCamera) }
        if (hasCamera) RoundButton(Icons.Rounded.Cameraswitch, stringResource(R.string.flip_camera), IDLE, onClick = call::flipCamera)
        RoundButton(
            if (state.isMicrophoneOn) Icons.Rounded.Mic else Icons.Rounded.MicOff,
            stringResource(R.string.microphone), if (state.isMicrophoneOn) IDLE else ACTIVE,
        ) { call.setMicrophone(!state.isMicrophoneOn) }
        RoundButton(Icons.Rounded.CallEnd, stringResource(R.string.hang_up), END, onClick = call::hangUp)
    }

/** Rings members of the group who are not in the call. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteButton(call: GroupCall, state: CallState) {
    val session = LocalSession.current
    var isOpen by remember { mutableStateOf(false) }
    IconButton({ isOpen = true }, Modifier.size(48.dp)) { Icon(Icons.Rounded.PersonAdd, stringResource(R.string.add_people)) }
    if (!isOpen) return
    val members by remember { session.database.contacts().observeMembers(call.chatId) }.collectAsStateWithLifecycle(emptyList())
    val present = state.people.filter { it.presence in setOf(CallPerson.Presence.HERE, CallPerson.Presence.CONNECTING) }.map { it.memberId }.toSet()
    ModalBottomSheet({ isOpen = false }) {
        members.filter { it.memberId !in present && it.memberId != session.account.memberId }.forEach { member ->
            PersonRow(
                Contact(member.memberId, name = member.name.orEmpty(), photoId = member.photoId.orEmpty()),
                Modifier.clickable { isOpen = false; call.invite(listOf(member.memberId)) },
            )
        }
    }
}

/** Switches between the ear and the speaker, or offers a choice if there is a headset as well. */
@Composable
private fun SoundButton() {
    val sound = LocalSession.current.calls.sound
    val outputs by sound.outputs.collectAsStateWithLifecycle()
    val output by sound.output.collectAsStateWithLifecycle()
    var isOpen by remember { mutableStateOf(false) }
    Box {
        RoundButton(output.icon, stringResource(output.label), if (output == SoundOutput.EARPIECE) IDLE else ACTIVE) {
            if (outputs.size > 2) isOpen = true else outputs.firstOrNull { it != output }?.let(sound::use)
        }
        DropdownMenu(isOpen, { isOpen = false }) {
            for (choice in outputs) DropdownMenuItem(
                text = { Text(stringResource(choice.label)) },
                onClick = { isOpen = false; sound.use(choice) },
                leadingIcon = { Icon(choice.icon, null) },
                trailingIcon = { if (choice == output) Icon(Icons.Rounded.Check, null) },
            )
        }
    }
}

private val SoundOutput.icon: ImageVector
    get() = when (this) {
        SoundOutput.EARPIECE -> Icons.Rounded.PhoneInTalk
        SoundOutput.SPEAKER -> Icons.AutoMirrored.Rounded.VolumeUp
        SoundOutput.WIRED -> Icons.Rounded.Headset
        SoundOutput.BLUETOOTH -> Icons.Rounded.Bluetooth
    }

private val SoundOutput.label: Int
    get() = when (this) {
        SoundOutput.EARPIECE -> R.string.earpiece
        SoundOutput.SPEAKER -> R.string.speaker
        SoundOutput.WIRED -> R.string.headset
        SoundOutput.BLUETOOTH -> R.string.bluetooth
    }

@Composable
private fun RoundButton(icon: ImageVector, label: String?, color: Color, size: Int = 60, onClick: () -> Unit) =
    Surface(onClick, Modifier.size(size.dp), shape = CircleShape, color = color, contentColor = if (color == ACTIVE) Color.Black else Color.White) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size((size * 0.45f).dp)) }
    }

private val END = Color(0xFFDC2626)
private val ANSWER = Color(0xFF16A34A)
private val ACTIVE = Color(0xFFF4F4F5)
private val IDLE = Color(0x33FFFFFF)
