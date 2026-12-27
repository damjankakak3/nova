package hu.xtn.nova.ui.navigation

import kotlinx.serialization.Serializable

@Serializable data object ChatsRoute
@Serializable data object CallsRoute
@Serializable data object ContactsRoute
@Serializable data object SettingsRoute

@Serializable data object ArchivedChatsRoute
/** Searches everything, or only the chat with this id. */
@Serializable data class SearchRoute(val chatId: Long? = null)
@Serializable data object NewGroupRoute

/** Opens at [messageId] when it is given. */
@Serializable data class ConversationRoute(val chatId: Long, val messageId: Long? = null)
@Serializable data class ChatInfoRoute(val chatId: Long)
@Serializable data class AddMembersRoute(val chatId: Long)
@Serializable data class MediaViewerRoute(val messageId: Long)
@Serializable data class VideoNoteRoute(val chatId: Long)
@Serializable data class SafetyNumberRoute(val memberId: String)

@Serializable data object LinkRoute
@Serializable data object ConnectionRoute
@Serializable data object AppearanceRoute
@Serializable data object PrivacyRoute
@Serializable data object ChatSettingsRoute
@Serializable data object NotificationSettingsRoute
@Serializable data object StorageRoute
@Serializable data object EncryptionRoute
@Serializable data object LinkedDevicesRoute
