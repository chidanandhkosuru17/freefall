package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "execution_sessions")
data class ExecutionSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goal: String,
    val providerLabel: String,
    val modelId: String,
    val isDryRun: Boolean,
    val isDemo: Boolean,
    val source: String, // "VOICE", "TEXT", "MCP", "DEMO"
    val finalOutcome: String, // "RUNNING", "COMPLETED", "DRY_RUN", "HALTED", "ERROR"
    val createdAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null
)

@Entity(
    tableName = "action_steps",
    foreignKeys = [
        ForeignKey(
            entity = ExecutionSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class ActionStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val stepIndex: Int,
    val targetPackage: String,
    val actionType: String,
    val targetLabel: String,
    val xNorm: Float?,
    val yNorm: Float?,
    val reasoning: String,
    val riskCategory: String,
    val riskReason: String,
    val outcome: String, // "EXECUTED", "DRY_RUN", "APPROVED", "DENIED", "ABORTED", "FAILED"
    val latencyMs: Long,
    val requestPayloadJson: String,
    val rawResponseJson: String,
    val thumbnailBase64: String?,
    val timestampMs: Long = System.currentTimeMillis()
)

@Dao
interface SessionDao {
    @Query("SELECT * FROM execution_sessions ORDER BY createdAtMs DESC LIMIT 50")
    fun observeSessions(): Flow<List<ExecutionSessionEntity>>

    @Query("SELECT * FROM action_steps WHERE sessionId = :sessionId ORDER BY stepIndex ASC")
    fun observeStepsForSession(sessionId: Long): Flow<List<ActionStepEntity>>

    @Query("SELECT * FROM action_steps ORDER BY timestampMs DESC LIMIT 100")
    fun observeRecentSteps(): Flow<List<ActionStepEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ExecutionSessionEntity): Long

    @Query("UPDATE execution_sessions SET finalOutcome = :outcome, finishedAtMs = :finishedAtMs WHERE id = :sessionId")
    suspend fun updateSessionOutcome(sessionId: Long, outcome: String, finishedAtMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStep(step: ActionStepEntity): Long

    @Query("DELETE FROM execution_sessions")
    suspend fun clearAllSessions()
}

@Database(
    entities = [ExecutionSessionEntity::class, ActionStepEntity::class],
    version = 1,
    exportSchema = false
)
abstract class FreefallDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao

    companion object {
        @Volatile
        private var INSTANCE: FreefallDatabase? = null

        fun getInstance(context: Context): FreefallDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FreefallDatabase::class.java,
                    "freefall_audit.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
