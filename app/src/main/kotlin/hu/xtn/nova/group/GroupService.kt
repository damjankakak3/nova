package hu.xtn.nova.group

import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.contact.Profile
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Counter
import hu.xtn.nova.data.GroupMember
import hu.xtn.nova.data.GroupRole
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.ReceivedToken
import hu.xtn.nova.engine.Cooldown
import hu.xtn.nova.engine.GroupKeys
import hu.xtn.nova.engine.KeyExchange
import hu.xtn.nova.engine.MessageStore
import hu.xtn.nova.engine.Origin
import hu.xtn.nova.engine.runCatchingNetwork
import hu.xtn.nova.protocol.chat.EventKind
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.SeenBy
import hu.xtn.nova.protocol.chat.SeenByReply
import hu.xtn.nova.protocol.chat.seenByQuery
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.e2e.GroupKey
import hu.xtn.nova.protocol.e2e.GroupSecret
import hu.xtn.nova.protocol.e2e.SealedGroupName
import hu.xtn.nova.protocol.e2e.SealedGroupSecret
import hu.xtn.nova.protocol.e2e.SecureGroupReply
import hu.xtn.nova.protocol.group.GroupChange
import hu.xtn.nova.protocol.group.GroupCreated
import hu.xtn.nova.protocol.group.GroupInfoReply
import hu.xtn.nova.protocol.group.GroupJoined
import hu.xtn.nova.protocol.group.GroupMember as MemberOnServer
import hu.xtn.nova.protocol.group.GroupReply
import hu.xtn.nova.protocol.group.RecoveredGroups
import hu.xtn.nova.protocol.group.groupChangeAck
import hu.xtn.nova.protocol.group.groupInfoQuery
import hu.xtn.nova.protocol.group.joinGroup
import hu.xtn.nova.protocol.group.leaveGroup
import hu.xtn.nova.protocol.group.recoverGroups
import hu.xtn.nova.protocol.group.removeGroupMember
import hu.xtn.nova.protocol.group.renameGroup
import hu.xtn.nova.protocol.group.setGroupAdmin
import hu.xtn.nova.protocol.wire.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class GroupRequestRefused(val reason: GroupReply.Status) : Exception("the server refused a change of a group: $reason")

/** The groups this account is in: who is in them, what they are called, and every change to that. */
class GroupService(
    private val account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val contacts: ContactService,
    private val keyExchange: KeyExchange,
    private val groupKeys: GroupKeys,
    private val messageStore: MessageStore,
    private val scope: CoroutineScope,
) {
    private val chats = database.chats()
    private val members = database.contacts()
    private val counters = database.counters()
    private val lookups = Cooldown(60_000)
    private val restoredKeys = Cooldown(60_000)
    private val udid = account.credentials.udid

    fun register() {
        client.on(GroupChange.TYPE) { receive(GroupChange.read(it)) }
        client.on(RecoveredGroups.TYPE) { receive(RecoveredGroups.read(it)) }
    }

    /** Creates an encrypted group and returns its chat. People without Viber are left out. */
    suspend fun create(name: String, memberIds: List<String>): Long {
        var secret = groupKeys.seal(GroupSecret(GroupKey.generate(), name), memberIds)
        var created = requestCreation(secret)
        if (created.hasOutdatedKeys) {
            memberIds.forEach { keyExchange.refresh(it) }
            secret = groupKeys.seal(GroupSecret(GroupKey.generate(), name), memberIds)
            created = requestCreation(secret)
        }
        if (!created.isAccepted) throw GroupRequestRefused(GroupReply.Status.FAILED)
        return database.withTransaction {
            groupKeys.add(created.groupId, secret.key)
            val chat = chats.group(created.groupId).copy(title = name)
            chats.update(chat)
            members.putMembers(
                secret.sessions.keys.minus(account.memberId).map { GroupMember(chat.id, it) } +
                    GroupMember(chat.id, account.memberId, GroupRole.ADMIN),
            )
            note(chat, EventKind.GROUP_CREATED, name = name)
            chat.id
        }
    }

    private suspend fun requestCreation(secret: SealedGroupSecret): GroupCreated {
        val context = client.nextSequence()
        val reply = client.request(secret.createGroup(context, timerSeconds = 0)) {
            it.type == GroupCreated.TYPE && GroupCreated.read(it.body).context == context
        }
        return GroupCreated.read(reply.body)
    }

    suspend fun addMembers(chat: Chat, memberIds: List<String>) {
        val groupId = chat.groupId!!
        ensureKey(groupId)
        val key = checkNotNull(groupKeys.find(groupId))
        val secret = groupKeys.seal(GroupSecret(key, chat.title), memberIds)
        request { secret.addMembers(groupId, it) }
        refresh(groupId)
        note(chat, EventKind.MEMBERS_ADDED, memberIds)
    }

    suspend fun removeMember(chat: Chat, memberId: String) {
        request { removeGroupMember(udid, chat.groupId!!, memberId, it) }
        members.removeMembers(chat.id, listOf(memberId))
        note(chat, EventKind.MEMBERS_REMOVED, listOf(memberId))
    }

    suspend fun setAdmin(chat: Chat, memberId: String, isAdmin: Boolean) {
        request { setGroupAdmin(udid, chat.groupId!!, memberId, isAdmin, it) }
        members.putMembers(listOf(GroupMember(chat.id, memberId, if (isAdmin) GroupRole.ADMIN else GroupRole.MEMBER)))
        note(chat, EventKind.ROLE_CHANGED, listOf(memberId))
    }

    suspend fun rename(chat: Chat, name: String) {
        val groupId = chat.groupId!!
        ensureKey(groupId)
        val revision = refresh(groupId).revision
        val sealed = database.withTransaction {
            SealedGroupName.seal(name, client.awaitOnline().clientId, checkNotNull(groupKeys.find(groupId)))
                .also { groupKeys.store(groupId, it.key) }
        }
        request { renameGroup(udid, groupId, revision, sealed, it) }
        chats.setTitle(chat.id, name)
        note(chat, EventKind.GROUP_RENAMED, name = name)
    }

    /** Tells in the chat what this account did, as the server only tells the others. */
    private suspend fun note(chat: Chat, event: EventKind, memberIds: List<String> = emptyList(), name: String = "") =
        messageStore.addEvent(chat, MessageContent.Event(event, memberIds, name), Origin(token = null, senderId = null, System.currentTimeMillis()))

    suspend fun leave(chat: Chat) {
        request { leaveGroup(udid, chat.groupId!!, it) }
        chats.setIsMember(chat.id, false)
    }

    /** Joins the group behind an invite link and returns its chat. */
    suspend fun join(invite: String): Long {
        val sequence = client.nextSequence()
        val reply = client.request(joinGroup(invite, sequence)) {
            it.type == GroupJoined.TYPE && GroupJoined.read(it.body).sequence == sequence
        }
        val joined = GroupJoined.read(reply.body)
        when (joined.status) {
            GroupJoined.Status.OK -> Unit
            GroupJoined.Status.TOO_MANY_MEMBERS -> throw GroupRequestRefused(GroupReply.Status.TOO_MANY_MEMBERS)
            else -> throw GroupRequestRefused(GroupReply.Status.FAILED)
        }
        refresh(joined.groupId)
        groupKeys.request(joined.groupId)
        return chats.group(joined.groupId).id
    }

    private suspend fun request(change: (sequence: Long) -> Frame) {
        val sequence = client.nextSequence()
        val reply = client.request(change(sequence)) { GroupReply.read(it)?.sequence == sequence }
        val status = GroupReply.read(reply)!!.status
        if (status != GroupReply.Status.OK) throw GroupRequestRefused(status)
    }

    /** Fetches a group's members and properties. */
    suspend fun refresh(groupId: Long): GroupInfoReply {
        val sequence = client.nextSequence()
        val reply = client.request(groupInfoQuery(udid, groupId, sequence)) {
            it.type == GroupInfoReply.TYPE && GroupInfoReply.read(it.body).sequence == sequence
        }
        val info = GroupInfoReply.read(reply.body)
        when (info.status) {
            GroupInfoReply.Status.OK -> store(info)
            GroupInfoReply.Status.NOT_A_MEMBER -> chats.setIsMember(chats.group(groupId).id, false)
            GroupInfoReply.Status.FAILED -> throw GroupRequestRefused(GroupReply.Status.FAILED)
        }
        return info
    }

    /** Who has seen a message; null if the server does not know. */
    suspend fun seenBy(message: Message): List<SeenBy>? {
        val groupId = chats.find(message.chatId)?.groupId ?: return null
        val sequence = client.nextSequence()
        val query = seenByQuery(groupId, message.token ?: return null, message.senderId ?: account.memberId, message.sentAt, sequence)
        val reply = client.request(query) { it.type == SeenByReply.TYPE && SeenByReply.read(it.body).sequence == sequence }
        return SeenByReply.read(reply.body).people?.map { SeenBy(contacts.resolve(it.memberId), it.timeMs) }
    }

    /** Fetches the members of a group that has only been heard of so far. */
    suspend fun learn(groupId: Long) {
        val chat = chats.findGroup(groupId) ?: return
        if (members.members(chat.id).isEmpty() && lookups.tryUse(groupId)) refreshLater(groupId)
    }

    /** Makes sure there is a key to send to the group with, whatever it takes. */
    suspend fun ensureKey(groupId: Long) {
        if (groupKeys.find(groupId) != null) return
        val info = refresh(groupId)
        if (info.isEncrypted) groupKeys.await(groupId) else secure(info)
    }

    /** Encrypts a group that was created without encryption. */
    private suspend fun secure(info: GroupInfoReply) {
        val memberIds = info.members.map { it.memberId } - account.memberId
        val secret = groupKeys.seal(GroupSecret(GroupKey.generate(), info.name), memberIds)
        val reply = client.request(secret.secureGroup(info.groupId)) {
            it.type == SecureGroupReply.TYPE && SecureGroupReply.read(it.body).groupId == info.groupId
        }.let { SecureGroupReply.read(it.body) }
        if (!reply.isAccepted) {
            reply.membersWithoutKeys.forEach { keyExchange.repair(it) }
            throw GroupRequestRefused(GroupReply.Status.OUTDATED)
        }
        groupKeys.add(info.groupId, secret.key)
    }

    /** Fetches the groups an account was in before it was signed in here. */
    suspend fun recover() {
        if (counters.get(RECOVERED) == null) client.send(recoverGroups(udid))
    }

    /** Has [recover] look for groups once more. */
    suspend fun forgetRecovery() = counters.remove(RECOVERED)

    private suspend fun receive(recovered: RecoveredGroups) {
        contacts.learn(recovered.people.map { Profile(it.memberId, it.name, it.photoId, it.phone, it.encryptedId) })
        for (group in recovered.groups) database.withTransaction {
            val chat = chats.group(group.groupId)
            chats.update(chat.copy(title = group.name.ifEmpty { chat.title }, iconId = group.iconId.ifEmpty { chat.iconId }))
            members.putMembers(group.members.map { it.stored(chat.id) })
        }
        recovered.groups.filter { it.isEncrypted && groupKeys.find(it.groupId) == null }.forEach { groupKeys.request(it.groupId) }
        if (recovered.isLast) counters.put(Counter(RECOVERED, 1))
    }

    private suspend fun store(info: GroupInfoReply) {
        database.withTransaction {
            val chat = chats.group(info.groupId)
            chats.update(
                chat.copy(
                    title = info.name.ifEmpty { chat.title }, iconId = info.iconId, isCommunity = info.isCommunity,
                    timerSeconds = info.timerSeconds, isMember = true,
                ),
            )
            members.removeAllMembers(chat.id)
            val self = MemberOnServer(account.memberId, info.isAdmin)
            members.putMembers((info.members.filter { it.memberId != account.memberId } + self).map { it.stored(chat.id) })
        }
        contacts.learn(info.members.map { Profile(contacts.resolve(it.memberId), it.name, it.photoId) })
    }

    private suspend fun receive(change: GroupChange) {
        val actor = contacts.resolve(change.memberId)
        val understood = try {
            database.withTransaction {
                val isNew = database.receivedTokens().add(ReceivedToken(change.token, System.currentTimeMillis())) >= 0
                if (isNew) apply(change, actor)
            }
            true
        } catch (failure: DecryptionFailed) {
            // An old key delivered late does no harm. If the current one is outdated, the next message will tell.
            if (groupKeys.find(change.groupId) == null) groupKeys.request(change.groupId)
            if (actor.isNotEmpty()) keyExchange.repair(actor, change.secret?.sessionId ?: 0, change.token)
            refreshLater(change.groupId)
            false
        }
        client.send(groupChangeAck(change, understood))
        if (change.asksForKey) restoreKey(change.groupId, actor)
        contacts.learn(change.members.map { Profile(contacts.resolve(it.memberId), it.name, it.photoId) })
        learn(change.groupId)
    }

    /** Sends a group's key to [memberId], who has lost it. The server repeats the request until somebody does. */
    private fun restoreKey(groupId: Long, memberId: String) {
        if (memberId == account.memberId || !restoredKeys.tryUse(groupId to memberId)) return
        scope.launch {
            val chat = chats.findGroup(groupId) ?: return@launch
            val key = groupKeys.find(groupId)
                ?: return@launch Unit.also { Log.i("Nova", "a member wants the key of group $groupId, but it is missing here too") }
            // The server alone must not decide who can read a group.
            if (members.members(chat.id).none { it.memberId == memberId }) {
                Log.w("Nova", "someone who is not a member wants the key of group $groupId")
                return@launch
            }
            try {
                runCatchingNetwork {
                    keyExchange.refresh(memberId) // keys are mostly lost with a change of the device
                    val secret = groupKeys.seal(GroupSecret(key, chat.title), listOf(memberId))
                    request { secret.restoreKey(groupId, it) }
                    Log.i("Nova", "sent the key of group $groupId to a member who had lost it")
                }
            } catch (refusal: GroupRequestRefused) {
                Log.w("Nova", "the key of group $groupId was not passed on", refusal)
            }
        }
    }

    private suspend fun apply(change: GroupChange, actor: String) {
        val nameWithKey = change.secret?.let { groupKeys.receive(change.groupId, actor, it) }.orEmpty()
        val encryptedName = change.encryptedName?.let { groupKeys.openName(change.groupId, it) }.orEmpty()
        val plainName = change.attributes?.name ?: change.name
        val name = encryptedName.ifEmpty { nameWithKey }.ifEmpty { plainName }

        val affected = change.members.map { it.copy(memberId = contacts.resolve(it.memberId)) }
        val leaving = change.kind == GroupChange.Kind.MEMBER_LEFT || change.kind == GroupChange.Kind.MEMBERS_REMOVED
        val chat = chats.group(change.groupId).let { chat ->
            chat.copy(
                title = name.ifEmpty { chat.title },
                iconId = change.attributes?.takeIf { it.isIconChanged }?.iconId ?: chat.iconId,
                isCommunity = change.attributes?.isCommunity ?: chat.isCommunity,
                isMember = if (affected.any { it.memberId == account.memberId }) !leaving else chat.isMember,
            )
        }
        chats.update(chat)
        when {
            leaving -> members.removeMembers(chat.id, affected.map { it.memberId })
            // Asking for the key must not make anyone a member, as only members get it.
            change.kind != GroupChange.Kind.KEY_REQUESTED -> members.putMembers(affected.map { it.stored(chat.id) })
        }

        val event = change.toEvent(name, affected.map { it.memberId }) ?: return
        val senderId = actor.takeUnless { it == account.memberId }
        messageStore.addEvent(chat, event, Origin(change.token, senderId, change.timeMs))
    }

    private fun GroupChange.toEvent(name: String, memberIds: List<String>): MessageContent.Event? {
        val event = when (kind) {
            GroupChange.Kind.RENAMED -> EventKind.GROUP_RENAMED
            GroupChange.Kind.ATTRIBUTES_CHANGED -> when {
                encryptedName != null || attributes?.isNameChanged == true -> EventKind.GROUP_RENAMED
                attributes?.isIconChanged == true -> EventKind.GROUP_ICON_CHANGED
                else -> return null
            }
            GroupChange.Kind.MEMBERS_ADDED -> EventKind.MEMBERS_ADDED
            GroupChange.Kind.MEMBER_LEFT -> EventKind.MEMBER_LEFT
            GroupChange.Kind.MEMBERS_REMOVED -> EventKind.MEMBERS_REMOVED
            GroupChange.Kind.ROLE_CHANGED -> EventKind.ROLE_CHANGED
            GroupChange.Kind.KEY_CHANGED, GroupChange.Kind.KEY_RESTORED, GroupChange.Kind.KEY_REQUESTED, GroupChange.Kind.OTHER ->
                return null
        }
        return MessageContent.Event(event, memberIds, value = if (event == EventKind.GROUP_RENAMED) name else "")
    }

    private fun refreshLater(groupId: Long) = scope.launch {
        try {
            runCatchingNetwork { refresh(groupId) }
        } catch (_: GroupRequestRefused) {
            // The group is gone; what has been received stays.
        }
    }

    private suspend fun MemberOnServer.stored(chatId: Long) =
        GroupMember(chatId, contacts.resolve(memberId), if (isAdmin) GroupRole.ADMIN else GroupRole.MEMBER)

    private companion object {
        const val RECOVERED = "groups recovered"
    }
}
