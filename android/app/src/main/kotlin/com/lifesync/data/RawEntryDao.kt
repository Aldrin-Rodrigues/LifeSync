package com.lifesync.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface RawEntryDao {
    // Default ABORT strategy: a duplicate idempotencyKey throws rather than
    // silently overwriting, since a UUID collision here would indicate a bug,
    // not an expected retry (retries are deduplicated server-side instead).
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: RawEntry): Long

    @Query("SELECT * FROM raw_entries ORDER BY loggedAt DESC")
    suspend fun getAll(): List<RawEntry>

    // Room re-emits on every raw_entries write, including markSynced() from
    // SyncWorker running on a background WorkManager thread — this is what
    // lets the synced-status dot update live without a manual refresh.
    @Query("SELECT * FROM raw_entries ORDER BY loggedAt DESC")
    fun observeAll(): Flow<List<RawEntry>>

    @Query("SELECT * FROM raw_entries WHERE synced = 0")
    suspend fun getUnsynced(): List<RawEntry>

    @Query("UPDATE raw_entries SET synced = 1 WHERE id = :id")
    suspend fun markSynced(id: Long)

    // meals/workouts cascade on delete, so this can't orphan extracted rows.
    @Query("DELETE FROM raw_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    // --- Reconcile pass 1: get the irreplaceable text off the device first. ---

    /**
     * Rows owned by a session that is still running are held back: the row's
     * rawText is a placeholder until the session ends, and `Raw Entries` is
     * append-only, so exporting early would pin the placeholder there forever
     * (architecture.md §2.7). This is the one place the export path knows
     * about the workout tables; the parse path still doesn't.
     */
    @Query(
        """
        SELECT * FROM raw_entries
        WHERE rawExportedAt IS NULL
          AND id NOT IN (SELECT rawEntryId FROM workout_sessions WHERE endedAt IS NULL)
        ORDER BY loggedAt
        """,
    )
    suspend fun getUnexportedRaw(): List<RawEntry>

    // `synced` is set here too: nothing else writes it now that SyncWorker is
    // gone, and the home screen still renders a per-entry dot from it. Both
    // go away with the rest of the server path.
    /** Only ever called before first export — see [getUnexportedRaw]. */
    @Query("UPDATE raw_entries SET rawText = :rawText WHERE id = :id")
    suspend fun updateRawText(id: Long, rawText: String)

    @Query("UPDATE raw_entries SET rawExportedAt = :exportedAt, synced = 1 WHERE id = :id")
    suspend fun markRawExported(id: Long, exportedAt: Instant)

    // --- Reconcile pass 2: parse. ---

    @Query("SELECT * FROM raw_entries WHERE parseStatus = 'pending' ORDER BY loggedAt")
    suspend fun getPending(): List<RawEntry>

    /** Retryable failures are picked up again by a later run. */
    @Query("SELECT * FROM raw_entries WHERE parseStatus = 'failed' ORDER BY loggedAt")
    suspend fun getFailed(): List<RawEntry>

    // parseError is cleared rather than left behind: a row retried after the
    // API was down would otherwise read 'parsed' while still carrying the old
    // error, which contradicts itself.
    @Query("UPDATE raw_entries SET parseStatus = 'parsed', parseError = NULL WHERE id = :id")
    suspend fun markParsed(id: Long)

    @Query("UPDATE raw_entries SET parseStatus = 'failed', parseError = :error WHERE id = :id")
    suspend fun markFailed(id: Long, error: String)

    /** Manual retry of a failed parse (T10's retap). */
    @Query("UPDATE raw_entries SET parseStatus = 'pending', parseError = NULL WHERE id = :id")
    suspend fun markPendingForRetry(id: Long)

    // --- Reconcile pass 3: parsed rows join back to raw_entries by key. ---

    @Query("SELECT id, idempotencyKey FROM raw_entries WHERE id IN (:ids)")
    suspend fun idempotencyKeysFor(ids: List<Long>): List<IdempotencyKey>
}
