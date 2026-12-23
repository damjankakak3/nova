package hu.xtn.nova.contact

import hu.xtn.nova.data.NovaDatabase

class ContactService(private val database: NovaDatabase) {
    /**
     * The member id behind any id the server uses for a person. A person who is not known yet keeps the
     * given id until a lookup has found their member id.
     */
    suspend fun resolve(id: String): String = database.contacts().findByAnyId(id)?.memberId ?: id

    /** Notes in the chat that a person's safety number has changed. */
    suspend fun onIdentityChanged(memberId: String) {
    }
}
