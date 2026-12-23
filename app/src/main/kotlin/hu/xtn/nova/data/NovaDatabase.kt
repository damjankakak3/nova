package hu.xtn.nova.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.Quote
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Database(
    version = 1,
    entities = [
        Chat::class, Message::class, Reaction::class, Contact::class, GroupMember::class, OutboxEntry::class,
        StoredPreKey::class, PeerIdentity::class, StoredSession::class, StoredGroupKey::class, Counter::class,
    ],
)
@TypeConverters(JsonConverters::class)
abstract class NovaDatabase : RoomDatabase() {
    abstract fun chats(): ChatDao
    abstract fun messages(): MessageDao
    abstract fun contacts(): ContactDao
    abstract fun outbox(): OutboxDao
    abstract fun keys(): KeyDao
    abstract fun counters(): CounterDao

    companion object {
        private const val FILE = "nova.db"

        fun open(context: Context): NovaDatabase = Room.databaseBuilder(context, NovaDatabase::class.java, FILE).build()

        /** Removes everything that belonged to the account. The database must be closed. */
        fun delete(context: Context) {
            context.deleteDatabase(FILE)
        }
    }
}

/** A number that has to survive restarts. */
@Entity(tableName = "counters")
class Counter(@PrimaryKey val name: String, val value: Long)

@Dao
interface CounterDao {
    @Query("SELECT value FROM counters WHERE name = :name")
    suspend fun get(name: String): Long?

    @Upsert
    suspend fun put(counter: Counter)

    @Transaction
    suspend fun increment(name: String): Long = ((get(name) ?: 0) + 1).also { put(Counter(name, it)) }
}

class JsonConverters {
    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter
    fun contentToJson(content: MessageContent): String = json.encodeToString(content)

    @TypeConverter
    fun contentFromJson(value: String): MessageContent = json.decodeFromString(value)

    @TypeConverter
    fun quoteToJson(quote: Quote?): String? = quote?.let { json.encodeToString(it) }

    @TypeConverter
    fun quoteFromJson(value: String?): Quote? = value?.let { json.decodeFromString(it) }

    @TypeConverter
    fun actionToJson(action: PendingAction): String = json.encodeToString(action)

    @TypeConverter
    fun actionFromJson(value: String): PendingAction = json.decodeFromString(value)
}
