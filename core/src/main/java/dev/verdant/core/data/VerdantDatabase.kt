package dev.verdant.core.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Account row. Tokens live only inside [secret], encrypted with [dev.verdant.core.security.SecretCipher]. */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val type: String,
    val username: String,
    val uuid: String,
    val secret: String,
    val authServerUrl: String?,
    val authServerName: String?,
    val skinPath: String?,
    val capePath: String?,
    val slimModel: Boolean,
    val expiresAt: Long,
    val createdAt: Long,
    val sortIndex: Int = 0,
)

/** Saved authlib-injector servers (Zalith's "auth servers" list). */
@Entity(tableName = "auth_servers")
data class AuthServerEntity(
    @PrimaryKey val apiRoot: String,
    val name: String,
    val addedAt: Long,
)

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY sortIndex, createdAt")
    fun observe(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY sortIndex, createdAt")
    suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: String): AccountEntity?

    @Upsert
    suspend fun upsert(entity: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface AuthServerDao {
    @Query("SELECT * FROM auth_servers ORDER BY addedAt")
    fun observe(): Flow<List<AuthServerEntity>>

    @Upsert
    suspend fun upsert(entity: AuthServerEntity)

    @Query("DELETE FROM auth_servers WHERE apiRoot = :apiRoot")
    suspend fun delete(apiRoot: String)
}

@Database(entities = [AccountEntity::class, AuthServerEntity::class], version = 1, exportSchema = true)
abstract class VerdantDatabase : RoomDatabase() {
    abstract fun accounts(): AccountDao
    abstract fun authServers(): AuthServerDao
}
