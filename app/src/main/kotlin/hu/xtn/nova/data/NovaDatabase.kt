package hu.xtn.nova.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.Quote
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Database(
    version = 3,
    entities = [
        Chat::class, Message::class, Reaction::class, Contact::class, GroupMember::class, OutboxEntry::class,
        StoredPreKey::class, PeerIdentity::class, StoredSession::class, StoredGroupKey::class, Counter::class,
        ReceivedToken::class, PollOptionText::class,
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
    abstract fun receivedTokens(): ReceivedTokenDao

    companion object {
        private const val FILE = "nova.db"

        fun open(context: Context): NovaDatabase = Room.databaseBuilder(context, NovaDatabase::class.java, FILE)
            .addMigrations(From1To2, From2To3)
            .build()

        /** The database and the log of its latest changes. */
        fun files(context: Context): List<File> = listOf(FILE, "$FILE-wal").map(context::getDatabasePath)

        fun size(context: Context): Long = files(context).sumOf(File::length)

        /** Removes everything that belonged to the account. The database must be closed. */
        fun delete(context: Context) {
            context.deleteDatabase(FILE)
        }
    }
}

private object From1To2 : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN deliveredAt INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN readAt INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN isRetracted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chats ADD COLUMN note TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE TABLE IF NOT EXISTS `poll_options` (`token` INTEGER NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`token`))")
    }
}

private object From2To3 : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE peer_sessions ADD COLUMN startToken INTEGER NOT NULL DEFAULT 0")
    }
}

/** A number that has to survive restarts. */
@Entity(tableName = "counters")
class Counter(@PrimaryKey val name: String, val value: Long)

@Dao
interface CounterDao {
    @Query("SELECT value FROM counters WHERE name = :name")
    suspend fun get(name: String): Long?

    @Query("SELECT value FROM counters WHERE name = :name")
    fun observe(name: String): Flow<Long?>

    @Upsert
    suspend fun put(counter: Counter)

    @Query("DELETE FROM counters WHERE name = :name")
    suspend fun remove(name: String)

    @Transaction
    suspend fun increment(name: String): Long = ((get(name) ?: 0) + 1).also { put(Counter(name, it)) }
}

/**
 * An incoming message that has been dealt with. The server repeats a message until it is acknowledged, and
 * a repeated one must neither be decrypted again nor bring back what was deleted in the meantime.
 */
@Entity(tableName = "received_tokens")
class ReceivedToken(@PrimaryKey val token: Long, val receivedAt: Long)

@Dao
interface ReceivedTokenDao {
    /** Returns -1 when the token is known. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(token: ReceivedToken): Long

    @Query("SELECT EXISTS(SELECT 1 FROM received_tokens WHERE token = :token)")
    suspend fun contains(token: Long): Boolean

    @Query("DELETE FROM received_tokens WHERE receivedAt < :before")
    suspend fun prune(before: Long)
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
