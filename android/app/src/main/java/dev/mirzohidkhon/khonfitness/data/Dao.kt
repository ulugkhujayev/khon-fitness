package dev.mirzohidkhon.khonfitness.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow

@Dao
interface KhonDao {
    // exercises
    @Query("SELECT * FROM exercises ORDER BY name") fun exercises(): Flow<List<Exercise>>
    @Query("SELECT * FROM exercises") suspend fun exercisesOnce(): List<Exercise>
    @Query("SELECT * FROM exercises WHERE id = :id") suspend fun exercise(id: String): Exercise?
    @Upsert suspend fun upsert(exercise: Exercise)
    @Upsert suspend fun upsertExercises(list: List<Exercise>)
    @Query("DELETE FROM exercises WHERE id = :id") suspend fun deleteExercise(id: String)
    @Query("SELECT COUNT(*) FROM set_logs WHERE exerciseId = :id") suspend fun setLogCountFor(id: String): Int
    @Query("SELECT COUNT(*) FROM sessions WHERE exerciseId = :id") suspend fun cardioSessionCountFor(id: String): Int
    @Query("SELECT COUNT(*) FROM block_exercises WHERE exerciseId = :id") suspend fun blockExerciseCountFor(id: String): Int
    @Query("SELECT COUNT(*) FROM week_plan WHERE itemType = 'cardio' AND itemId = :id") suspend fun weekPlanCardioCountFor(id: String): Int
    @Query("SELECT COUNT(*) FROM day_overrides WHERE itemType = 'cardio' AND itemId = :id") suspend fun overrideCardioCountFor(id: String): Int
    @Query("UPDATE set_logs SET exerciseId = :to WHERE exerciseId = :from") suspend fun moveSetLogs(from: String, to: String)
    @Query("UPDATE sessions SET exerciseId = :to WHERE exerciseId = :from") suspend fun moveCardioSessions(from: String, to: String)
    @Query("UPDATE block_exercises SET exerciseId = :to WHERE exerciseId = :from") suspend fun moveBlockExercises(from: String, to: String)
    @Query("UPDATE week_plan SET itemId = :to WHERE itemType = 'cardio' AND itemId = :from") suspend fun movePlanCardio(from: String, to: String)
    @Query("UPDATE day_overrides SET itemId = :to WHERE itemType = 'cardio' AND itemId = :from") suspend fun moveOverrideCardio(from: String, to: String)
    /** Every use that fixes an exercise's kind: set logs, cardio sessions, block exercises, plan days and dated changes. */
    @Transaction suspend fun exerciseUsage(id: String): Int =
        setLogCountFor(id) + cardioSessionCountFor(id) + blockExerciseCountFor(id) + weekPlanCardioCountFor(id) + overrideCardioCountFor(id)
    @Query("UPDATE exercises SET archived = :archived WHERE id = :id") suspend fun setExerciseArchived(id: String, archived: Boolean)
    /** Deletes the exercise only while nothing uses it, checked in the same transaction; returns whether it did. */
    @Transaction suspend fun deleteExerciseIfUnused(id: String): Boolean {
        if (exerciseUsage(id) > 0) return false
        deleteExercise(id)
        return true
    }
    /**
     * Every use of [from] moves to [into], then [from] goes: all or nothing. Refused, with nothing written, when either
     * exercise is gone or they are the same one, checked in the same transaction. Returns whether it merged.
     */
    @Transaction suspend fun mergeExercise(from: String, into: String): Boolean {
        if (from == into || exercise(from) == null || exercise(into) == null) return false
        moveSetLogs(from, into); moveCardioSessions(from, into); moveBlockExercises(from, into)
        movePlanCardio(from, into); moveOverrideCardio(from, into); deleteExercise(from)
        return true
    }
    @Query("SELECT COUNT(DISTINCT sessionId) FROM set_logs WHERE exerciseId = :id") suspend fun setLogSessionCountFor(id: String): Int
    /** Archive (or unarchive) with the page's edits: the changed fields first ([saveExerciseEdits]), then the flag. */
    @Transaction suspend fun archiveExerciseWithEdits(opened: Exercise, edited: Exercise, archived: Boolean) {
        if (edited.name.isNotBlank()) saveExerciseEdits(opened, edited)
        setExerciseArchived(edited.id, archived)
    }
    /**
     * The exercise editor's Done: the fields changed from [opened] to [edited] go onto the row as it is now
     * ([mergeExerciseEdits]), so an import since the editor opened stays. A kind change is kept out when something
     * uses the exercise by now. A deleted exercise writes nothing.
     */
    @Transaction suspend fun saveExerciseEdits(opened: Exercise, edited: Exercise) {
        val current = exercise(edited.id) ?: return
        val merged = mergeExerciseEdits(current, opened, edited)
        upsert(if (merged.kind != current.kind && exerciseUsage(current.id) > 0) merged.copy(kind = current.kind) else merged)
    }

    // modalities
    @Query("SELECT * FROM modalities ORDER BY name") fun modalities(): Flow<List<Modality>>
    @Query("SELECT * FROM modalities") suspend fun modalitiesOnce(): List<Modality>
    @Upsert suspend fun upsert(modality: Modality)
    @Upsert suspend fun upsertModalities(list: List<Modality>)
    @Query("SELECT * FROM modalities WHERE id = :id") suspend fun modality(id: String): Modality?
    @Query("UPDATE modalities SET archived = :archived WHERE id = :id") suspend fun setModalityArchived(id: String, archived: Boolean)
    /** Archive (or unarchive) with the page's edits: the changed fields first ([saveModalityEdits]), then the flag. */
    @Transaction suspend fun archiveModalityWithEdits(opened: Modality, edited: Modality, archived: Boolean) {
        if (edited.name.isNotBlank()) saveModalityEdits(opened, edited)
        setModalityArchived(edited.id, archived)
    }
    /** The modality editor's Done: the changed fields onto the row as it is now ([mergeModalityEdits]); a deleted one writes nothing. */
    @Transaction suspend fun saveModalityEdits(opened: Modality, edited: Modality) {
        val current = modality(edited.id) ?: return
        upsert(mergeModalityEdits(current, opened, edited))
    }

    // programs
    @Query("SELECT * FROM programs ORDER BY sortOrder, name") fun programs(): Flow<List<Program>>
    @Query("SELECT * FROM programs") suspend fun programsOnce(): List<Program>
    @Query("SELECT * FROM programs WHERE id = :id") suspend fun program(id: String): Program?
    @Query("SELECT * FROM programs WHERE active = 1 LIMIT 1") suspend fun activeProgram(): Program?
    @Upsert suspend fun upsert(program: Program)
    @Upsert suspend fun upsertPrograms(list: List<Program>)
    @Query("UPDATE programs SET active = (id = :id)") suspend fun setActiveProgram(id: String)
    @Query("DELETE FROM programs WHERE id = :id") suspend fun deleteProgram(id: String)

    @Query("SELECT * FROM blocks ORDER BY sortOrder") fun blocks(): Flow<List<Block>>
    @Query("SELECT * FROM blocks WHERE programId = :programId ORDER BY sortOrder") suspend fun blocksFor(programId: String): List<Block>
    @Query("SELECT * FROM blocks") suspend fun blocksOnce(): List<Block>
    @Query("SELECT * FROM blocks WHERE id = :id") suspend fun block(id: String): Block?
    @Upsert suspend fun upsert(block: Block)
    @Upsert suspend fun upsertBlocks(list: List<Block>)
    @Query("DELETE FROM blocks WHERE id = :id") suspend fun deleteBlock(id: String)
    @Query("DELETE FROM blocks WHERE programId = :programId") suspend fun deleteBlocksFor(programId: String)

    @Query("SELECT * FROM block_exercises ORDER BY slot") fun blockExercises(): Flow<List<BlockExercise>>
    @Query("SELECT * FROM block_exercises WHERE blockId = :blockId ORDER BY slot") suspend fun blockExercisesFor(blockId: String): List<BlockExercise>
    @Query("SELECT * FROM block_exercises") suspend fun blockExercisesOnce(): List<BlockExercise>
    @Query("SELECT * FROM block_exercises WHERE blockId = :blockId AND slot = :slot ORDER BY id LIMIT 1") suspend fun blockExerciseAt(blockId: String, slot: Int): BlockExercise?
    @Upsert suspend fun upsert(be: BlockExercise)
    @Upsert suspend fun upsertBlockExercises(list: List<BlockExercise>)
    @Query("DELETE FROM block_exercises WHERE id = :id") suspend fun deleteBlockExercise(id: String)
    @Query("DELETE FROM block_exercises WHERE blockId = :blockId") suspend fun deleteBlockExercisesFor(blockId: String)

    // program editors: each edit writes its own columns onto the row as it is now, never a whole row the screen holds
    @Query("UPDATE programs SET name = :name WHERE id = :id") suspend fun setProgramName(id: String, name: String)
    @Query("SELECT COALESCE(MAX(sortOrder) + 1, 0) FROM programs") suspend fun nextProgramOrder(): Int
    @Query("UPDATE blocks SET superset = :superset WHERE id = :id") suspend fun setBlockSuperset(id: String, superset: Boolean)
    @Query("UPDATE blocks SET sortOrder = :sortOrder WHERE id = :id") suspend fun setBlockOrder(id: String, sortOrder: Int)
    @Query("SELECT COALESCE(MAX(sortOrder) + 1, 0) FROM blocks WHERE programId = :programId") suspend fun nextBlockOrder(programId: String): Int
    @Query("UPDATE block_exercises SET exerciseId = :exerciseId WHERE id = :id") suspend fun setBlockExerciseExercise(id: String, exerciseId: String)
    @Query("UPDATE block_exercises SET sets = :sets WHERE id = :id") suspend fun setBlockExerciseSets(id: String, sets: Int)
    /** Min reps, with max raised to it when lower, both against the stored row. */
    @Query("UPDATE block_exercises SET minReps = :reps, maxReps = MAX(maxReps, :reps) WHERE id = :id") suspend fun setBlockExerciseMinReps(id: String, reps: Int)
    /** Max reps, with min lowered to it when higher, both against the stored row. */
    @Query("UPDATE block_exercises SET maxReps = :reps, minReps = MIN(minReps, :reps) WHERE id = :id") suspend fun setBlockExerciseMaxReps(id: String, reps: Int)
    @Query("DELETE FROM block_exercises WHERE blockId IN (SELECT id FROM blocks WHERE programId = :programId)") suspend fun deleteBlockExercisesOfProgram(programId: String)
    @Query("UPDATE week_plan SET itemType = '${ItemType.REST}', itemId = NULL WHERE itemType = '${ItemType.PROGRAM}' AND itemId = :programId") suspend fun restPlanDaysOf(programId: String)
    /** Dated changes from [from] on that hold the program become rest; earlier days keep it, so History keeps their plan. */
    @Query("UPDATE day_overrides SET itemType = '${ItemType.REST}', itemId = NULL WHERE itemType = '${ItemType.PROGRAM}' AND itemId = :programId AND date >= :from") suspend fun restOverridesOf(programId: String, from: String)
    /** One program is always active: when none is, the first left in order takes the mark. */
    @Query("UPDATE programs SET active = 1 WHERE id = (SELECT id FROM programs ORDER BY sortOrder, name LIMIT 1) AND NOT EXISTS (SELECT 1 FROM programs WHERE active = 1)")
    suspend fun keepOneActiveProgram()

    /** A new program, after the others in order; made the active one when [Program.active]. */
    @Transaction suspend fun createProgram(p: Program) {
        upsert(p.copy(sortOrder = nextProgramOrder()))
        if (p.active) setActiveProgram(p.id)
    }

    /**
     * A program and all it holds: its blocks and their exercises go, and the active mark moves to the first program
     * left. Plan days and dated changes that hold it become rest from [today] on. Days before [today] keep it: past
     * dates of its template weekdays first get auto overrides (as a template edit does), so History still counts them
     * as planned.
     */
    @Transaction suspend fun deleteProgramFully(id: String, today: LocalDate) {
        val overrides = overridesOnce()
        val first = PlanRules.freezeFrom(sessionsOnce().map { it.date } + stretchSessionsOnce().map { it.date } + bodyweightsOnce().map { it.date } + windowDaysOnce().map { it.date } + overrides.map { it.date }, today)
        val taken = overrides.map { it.date }.toSet()
        upsertOverrides(weekPlanOnce().filter { it.itemType == ItemType.PROGRAM && it.itemId == id }
            .flatMap { PlanRules.datesToFreeze(it.weekday, first, today, taken) }.map { DayOverride(it.iso(), ItemType.PROGRAM, id, auto = true) })
        deleteBlockExercisesOfProgram(id); deleteBlocksFor(id); deleteProgram(id)
        restPlanDaysOf(id); restOverridesOf(id, today.iso()); keepOneActiveProgram()
    }

    /** A new block with its first exercise, after its program's other blocks, so no block is ever saved empty. */
    @Transaction suspend fun createBlock(b: Block, first: BlockExercise) {
        upsert(b.copy(sortOrder = nextBlockOrder(b.programId)))
        upsert(first.copy(blockId = b.id))
    }

    /**
     * A pick for a block's slot, against the stored rows: the slot's row gets only its exercise, or a new row ([newRowId])
     * when the slot has none. A deleted block writes nothing.
     */
    @Transaction suspend fun setSlotExercise(blockId: String, slot: Int, exerciseId: String, newRowId: String) {
        if (block(blockId) == null) return
        val row = blockExerciseAt(blockId, slot)
        if (row != null) setBlockExerciseExercise(row.id, exerciseId) else upsert(BlockExercise(newRowId, blockId, slot, exerciseId))
    }

    @Transaction suspend fun deleteBlockFully(id: String) { deleteBlockExercisesFor(id); deleteBlock(id) }

    /** Moves a block [delta] places within its program, by the stored order, and numbers the program's blocks from 0. */
    @Transaction suspend fun moveBlock(id: String, delta: Int) {
        val block = blocksOnce().find { it.id == id } ?: return
        moveInOrder(blocksFor(block.programId).map { it.id }, id, delta).forEachIndexed { i, b -> setBlockOrder(b, i) }
    }

    // A program as sessions read it: one total order, so a position always names the same row ([programSnapshot]).
    @Query("SELECT * FROM blocks WHERE programId = :programId ORDER BY sortOrder, id") suspend fun blocksInOrder(programId: String): List<Block>
    @Query("SELECT * FROM block_exercises WHERE blockId IN (SELECT id FROM blocks WHERE programId = :programId) ORDER BY slot, id")
    suspend fun programRowsInOrder(programId: String): List<BlockExercise>
    /**
     * The program as a session starts from it ([ProgramSnapshot]), read in one transaction: blocks by (sortOrder, id),
     * each block's rows by (slot, id), rows whose exercise is gone left out; the fingerprint covers every raw row.
     * Null when the program is gone. Session start and the swap's "Update the program too" both read only this.
     */
    @Transaction suspend fun programSnapshot(programId: String): ProgramSnapshot? {
        val program = program(programId) ?: return null
        val blocks = blocksInOrder(programId).sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val rows = programRowsInOrder(programId)
        val exercises = exercisesOnce().associateBy { it.id }
        val byBlock = rows.groupBy { it.blockId }
        val detail = ProgramDetail(program, blocks.map { b ->
            BlockDetail(b, byBlock[b.id].orEmpty().sortedWith(compareBy({ it.slot }, { it.id })).mapNotNull { be -> exercises[be.exerciseId]?.let { be to it } })
        })
        return ProgramSnapshot(detail, programFingerprint(programId, blocks, rows))
    }

    // sessions
    @Query("SELECT * FROM sessions ORDER BY date DESC, startedAt DESC") fun sessions(): Flow<List<Session>>
    @Query("SELECT * FROM sessions") suspend fun sessionsOnce(): List<Session>
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun session(id: String): Session?
    @Query("SELECT * FROM sessions WHERE id = :id") fun sessionFlow(id: String): Flow<Session?>
    @Query("SELECT * FROM sessions WHERE finishedAt IS NULL ORDER BY startedAt DESC LIMIT 1") fun unfinishedSession(): Flow<Session?>
    @Query("SELECT * FROM sessions WHERE finishedAt IS NULL ORDER BY startedAt DESC LIMIT 1") suspend fun unfinishedSessionOnce(): Session?
    @Upsert suspend fun upsert(session: Session)
    @Upsert suspend fun upsertSessions(list: List<Session>)
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun deleteSession(id: String)
    // One field of a session the user or the timer edits in place: a whole-row write from a snapshot would undo an edit
    // that landed after the snapshot was read.
    @Query("UPDATE sessions SET date = :date WHERE id = :id") suspend fun setSessionDate(id: String, date: String)
    @Query("UPDATE sessions SET effort = :effort WHERE id = :id") suspend fun setSessionEffort(id: String, effort: Int?)
    @Query("UPDATE sessions SET note = :note WHERE id = :id") suspend fun setSessionNote(id: String, note: String)
    @Query("UPDATE sessions SET timeSec = :timeSec WHERE id = :id") suspend fun setSessionTime(id: String, timeSec: Int?)
    @Query("UPDATE sessions SET finishedAt = :finishedAt WHERE id = :id") suspend fun setSessionFinishedAt(id: String, finishedAt: Long?)
    @Query("UPDATE sessions SET timerRun = :run WHERE id = :id") suspend fun setTimerRun(id: String, run: Int)
    @Query("UPDATE sessions SET timedFrom = :from, timedTo = :to, timerDone = :run WHERE id = :id")
    suspend fun setTimerClock(id: String, from: Long?, to: Long?, run: Int)
    @Query("UPDATE interval_logs SET startedAt = NULL, endedAt = NULL WHERE sessionId = :sessionId") suspend fun clearRoundTimes(sessionId: String)
    @Query("UPDATE interval_logs SET startedAt = :startedAt, endedAt = :endedAt WHERE sessionId = :sessionId AND `index` = :index")
    suspend fun setRoundTimes(sessionId: String, index: Int, startedAt: Long, endedAt: Long)

    /** The Start of a timer run: the session's next run number (`timerRun + 1`) is stored and returned. Null when the session is gone. */
    @Transaction suspend fun startTimerRun(id: String): TimerStart? {
        val session = session(id) ?: return null
        val run = (session.timerRun ?: 0) + 1
        setTimerRun(id, run)
        return TimerStart(run, session.timeSec)
    }

    /**
     * The end of a timer run, accepted only when the session exists, [current] (the repository generation is still the
     * one the commit call began with), `timerRun` is the run's number, and `timerDone` is not. Then the duration when
     * `timeSec` is still the value noted at Start, the range and every round's times by index (null for an untrusted
     * run and for rounds that did not run), and `timerDone`. A run without a number writes only the duration, and only
     * into a session with neither a duration nor a run.
     */
    @Transaction suspend fun commitTimerRun(r: TimerRunResult, current: () -> Boolean): TimerCommit {
        if (!current()) return TimerCommit.RETRY
        val session = session(r.sessionId) ?: return TimerCommit.GONE
        val run = r.run
        if (run == null) {
            if (session.timeSec != null || session.timerRun != null) return TimerCommit.DROPPED
            setSessionTime(r.sessionId, r.durationSec)
            return TimerCommit.COMMITTED
        }
        if (session.timerRun != run || session.timerDone == run) return TimerCommit.DROPPED
        if (session.timeSec == r.notedTimeSec) setSessionTime(r.sessionId, r.durationSec)
        setTimerClock(r.sessionId, r.from, r.to, run)
        clearRoundTimes(r.sessionId)
        r.rounds.forEach { setRoundTimes(r.sessionId, it.index, it.startedAt, it.endedAt) }
        return TimerCommit.COMMITTED
    }
    @Query("UPDATE set_logs SET status = '${SetStatus.SKIPPED}', checkedAt = NULL WHERE sessionId = :sessionId AND status = '${SetStatus.PENDING}'")
    suspend fun skipPendingSets(sessionId: String)
    @Query("UPDATE sessions SET timedFrom = :from, timedTo = :to WHERE id = :id AND timedFrom IS NULL")
    suspend fun setSessionRangeIfNone(id: String, from: Long, to: Long): Int
    /**
     * Ends an unfinished session: its pending sets become skipped and [Session.finishedAt] is set. A gym session also
     * stores its range ([gymRange]) when it has none. A missing or finished session writes nothing. Returns whether it
     * finished the session.
     */
    @Transaction suspend fun finishSession(id: String, finishedAt: Long, elapsedMs: Long): Boolean {
        val session = session(id) ?: return false
        if (session.finished) return false
        skipPendingSets(id)
        setSessionFinishedAt(id, finishedAt)
        if (session.itemType == ItemType.PROGRAM && session.timedFrom == null) {
            val stamps = setLogsOnce(id).filter { it.status == SetStatus.DONE }.mapNotNull { it.checkedAt }
            gymRange(session, stamps, finishedAt, elapsedMs)?.let { setSessionRangeIfNone(id, it.fromMs, it.toMs) }
        }
        return true
    }
    /**
     * "Use this time range" for a finished gym session without a range ([confirmableRange]): stored only while [from] and
     * [to] are still the session's `startedAt` and `finishedAt`, checked in this transaction with the [zone] it reads.
     * Else nothing is written.
     */
    @Transaction suspend fun confirmRange(id: String, from: Long, to: Long, zone: () -> ZoneId): ConfirmRangeResult {
        val session = session(id) ?: return ConfirmRangeResult.Refused(RangeRefusal.MISSING)
        confirmableRange(session, zone())?.let { return ConfirmRangeResult.Refused(it) }
        if (session.startedAt != from || session.finishedAt != to) return ConfirmRangeResult.Refused(RangeRefusal.BOUNDS_CHANGED)
        if (setSessionRangeIfNone(id, from, to) == 0) return ConfirmRangeResult.Refused(RangeRefusal.HAS_RANGE)
        return ConfirmRangeResult.Confirmed
    }
    /**
     * The cardio form's Save: the columns changed from [opened] to [edited] go onto the row as it is now, so a timer
     * write since the form opened stays ([mergeCardioEdits]); then each interval field the user touched, alone, by id
     * ([IntervalEdit]): an untouched field is never written and an interval deleted meanwhile stays deleted.
     * An unfinished session (a new entry, also after the timer's Stop) saves only when the merged row has a time, a
     * distance or laps ([cardioMissing]); else it is refused and nothing is written. A finished one (an edit from
     * History) is not checked. A deleted session writes nothing.
     */
    @Transaction suspend fun saveCardioEdits(opened: Session, edited: Session, intervalEdits: Map<String, IntervalEdit>, now: Long): CardioSaveResult {
        val current = session(edited.id) ?: return CardioSaveResult.Saved
        val merged = mergeCardioEdits(current, opened, edited, now)
        if (!current.finished) cardioMissing(merged)?.let { return CardioSaveResult.Refused(it) }
        upsert(merged)
        intervalEdits.forEach { (id, e) ->
            (e.avgHr as? Edit.Set)?.let { setIntervalAvgHr(id, it.value) }
            (e.watts as? Edit.Set)?.let { setIntervalWatts(id, it.value) }
        }
        return CardioSaveResult.Saved
    }
    /** A new session with its set and interval logs: all or nothing, so no session is ever saved without its logs. */
    @Transaction suspend fun insertSessionWithLogs(session: Session, setLogs: List<SetLog>, intervalLogs: List<IntervalLog>) {
        upsert(session); upsertSetLogs(setLogs); upsertIntervalLogs(intervalLogs)
    }
    /**
     * A program session started from [programSnapshot] in one transaction: the snapshot, its set logs prefilled from
     * the last done sets ([previousLogsByKey]), and the session with them. Returns the session and the program's
     * fingerprint the logs came from; null, with nothing written, when the program is gone.
     */
    @Transaction suspend fun startProgramSession(programId: String, session: Session): Pair<Session, String>? {
        val snapshot = programSnapshot(programId) ?: return null
        val s = session.copy(itemType = ItemType.PROGRAM, programId = programId, programName = snapshot.detail.program.name)
        insertSessionWithLogs(s, programLogs(s.id, snapshot.detail, previousLogsByKey(programId, s.id)), emptyList())
        return s to snapshot.fingerprint
    }
    /** Last done set for the same exercise and set index, from the most recent finished program session. */
    suspend fun previousLogsByKey(programId: String?, excludeSessionId: String): Map<String, SetLog> {
        val sessions = sessionsOnce().filter { it.finished && it.id != excludeSessionId && it.itemType == ItemType.PROGRAM }.sortedByDescending { it.startedAt }
        val result = HashMap<String, SetLog>()
        for (s in sessions) {
            for (l in setLogsOnce(s.id)) if (l.status == SetStatus.DONE && !result.containsKey(l.key())) result[l.key()] = l
        }
        return result
    }
    @Query("SELECT * FROM sessions WHERE sourceId IS NOT NULL OR linkedIds IS NOT NULL OR (itemType = '${ItemType.CARDIO}' AND timedFrom IS NOT NULL AND timedTo IS NOT NULL)")
    suspend fun importSessions(): List<Session>

    @Transaction suspend fun importLocal(zone: ZoneId, between: suspend () -> Unit): ImportLocal {
        val modalities = exercisesOnce().associate { it.id to it.modalityId }
        between()
        return importLocal(importSessions(), modalities, zone)
    }

    @Transaction suspend fun insertImportedSession(
        session: Session, intervalLogs: List<IntervalLog>, records: List<BandRecord>, timerPending: () -> Boolean, zone: () -> ZoneId,
        checked: suspend () -> Unit, heart: SessionHr?,
    ): ImportResult {
        val local = importLocal(zone()) {}
        if ((claimedIds(session) + records.map { it.id }).any { it in local.claimed }) return ImportResult.ALREADY_IMPORTED
        if (records.any { covered(it, local.runs) }) return ImportResult.COVERED
        if (timerPending()) return ImportResult.TIMER_PENDING
        checked()
        insertSessionWithLogs(session, emptyList(), intervalLogs)
        if (heart != null && heart.sessionId == session.id && hrWindow(session, zone()) == HrRange(heart.fromMs, heart.toMs)) {
            upsertSessionHr(heart)
        }
        return ImportResult.SAVED
    }

    @Query("SELECT * FROM set_logs WHERE sessionId = :sessionId ORDER BY `order`") fun setLogs(sessionId: String): Flow<List<SetLog>>
    @Query("SELECT * FROM set_logs WHERE sessionId = :sessionId ORDER BY `order`") suspend fun setLogsOnce(sessionId: String): List<SetLog>
    @Query("SELECT * FROM set_logs") fun allSetLogs(): Flow<List<SetLog>>
    @Query("SELECT * FROM set_logs") suspend fun allSetLogsOnce(): List<SetLog>
    @Upsert suspend fun upsert(log: SetLog)
    @Upsert suspend fun upsertSetLogs(list: List<SetLog>)
    // One field of a set the user edits in the live session: a whole-row write from the row on screen would undo
    // another field's save that has not come back yet (a weight typed, then the check tapped at once).
    /** A set's status; a status other than done also clears its [SetLog.checkedAt]. */
    @Query("UPDATE set_logs SET status = :status, checkedAt = CASE WHEN :status = '${SetStatus.DONE}' THEN checkedAt ELSE NULL END WHERE id = :id")
    suspend fun setSetStatus(id: String, status: String)
    @Query("UPDATE set_logs SET weightKg = :weightKg WHERE id = :id") suspend fun setSetWeight(id: String, weightKg: Double?)
    @Query("UPDATE set_logs SET reps = :reps WHERE id = :id") suspend fun setSetReps(id: String, reps: Int?)
    /**
     * The check on a set, written only when the stored set has reps above 0 and, unless it is a bodyweight one (step
     * 0 kg), a weight above 0 ([dev.mirzohidkhon.khonfitness.ui.screens.setMissing]). Returns whether it wrote. The
     * stored row decides, so a weight typed just before the check counts: writes run in the order they were sent.
     * In the same statement a pending or skipped set of an unfinished session gets [stamp] as its `checkedAt`; a done
     * set, or a set of a finished session, keeps its own.
     */
    @Query(
        "UPDATE set_logs SET status = '${SetStatus.DONE}', checkedAt = CASE WHEN status != '${SetStatus.DONE}' " +
            "AND EXISTS (SELECT 1 FROM sessions WHERE sessions.id = set_logs.sessionId AND sessions.finishedAt IS NULL) " +
            "THEN :stamp ELSE checkedAt END WHERE id = :id AND reps > 0 AND (stepKg <= 0 OR weightKg > 0)"
    )
    suspend fun checkSetStamped(id: String, stamp: Long?): Int
    @Query("SELECT sessions.* FROM sessions JOIN set_logs ON set_logs.sessionId = sessions.id WHERE set_logs.id = :setId")
    suspend fun sessionOfSet(setId: String): Session?
    /** [checkSetStamped] with the wall time [wallMs] as the stamp, only when the clocks are in step since the session's anchor. */
    @Transaction suspend fun checkSet(id: String, wallMs: Long, elapsedMs: Long): Int =
        checkSetStamped(id, verifiedWall(sessionOfSet(id)?.anchor, wallMs, elapsedMs))
    @Query("UPDATE set_logs SET exerciseId = :toId, exerciseName = :toName, stepKg = :stepKg WHERE sessionId = :sessionId AND blockIndex = :blockIndex AND slot = :slot")
    suspend fun swapSetExercise(sessionId: String, blockIndex: Int, slot: Int, toId: String, toName: String, stepKg: Double)
    /**
     * A swap of the sets at [blockIndex] and [slot] of a session (only the exercise columns), and, when [updateProgram],
     * of the program row at the same position of the [programSnapshot], in one transaction. The program changes only
     * while [origin] still holds: the session is there, unfinished, with the origin's start time and program, and the
     * program's fingerprint is the origin's (any change to its blocks or rows since refuses), and the position exists.
     * Else only the session changes, and the result says it was refused.
     */
    @Transaction suspend fun swapExercise(sessionId: String, blockIndex: Int, slot: Int, to: Exercise, updateProgram: Boolean, origin: SessionOrigin?): SwapResult {
        swapSetExercise(sessionId, blockIndex, slot, to.id, to.name, to.stepKg)
        if (!updateProgram) return SwapResult.SessionOnly(refused = false)
        val refused = SwapResult.SessionOnly(refused = true)
        if (origin == null) return refused
        val session = session(sessionId) ?: return refused
        if (session.finished || session.startedAt != origin.startedAt || session.programId != origin.programId) return refused
        val snapshot = programSnapshot(origin.programId) ?: return refused
        if (snapshot.fingerprint != origin.fingerprint) return refused
        val row = snapshot.detail.blocks.getOrNull(blockIndex)?.exercises?.getOrNull(slot)?.first ?: return refused
        setBlockExerciseExercise(row.id, to.id)
        return SwapResult.ProgramUpdated(programSnapshot(origin.programId)?.fingerprint ?: return refused)
    }
    /** A session with its set and interval logs: all or nothing. */
    @Transaction suspend fun deleteSessionWithLogs(id: String) { deleteSetLogsFor(id); deleteIntervalLogsFor(id); deleteSessionHr(id); deleteBandHr(id); deleteSession(id) }
    @Query("DELETE FROM set_logs WHERE sessionId = :sessionId") suspend fun deleteSetLogsFor(sessionId: String)

    @Query("SELECT * FROM interval_logs WHERE sessionId = :sessionId ORDER BY `index`") fun intervalLogs(sessionId: String): Flow<List<IntervalLog>>
    @Query("SELECT * FROM interval_logs") suspend fun intervalLogsOnce(): List<IntervalLog>
    @Query("SELECT * FROM interval_logs WHERE sessionId = :sessionId ORDER BY `index`") suspend fun intervalLogsFor(sessionId: String): List<IntervalLog>
    @Query("SELECT * FROM interval_logs") fun allIntervalLogs(): Flow<List<IntervalLog>>
    @Upsert suspend fun upsertIntervalLogs(list: List<IntervalLog>)
    @Query("UPDATE interval_logs SET avgHr = :avgHr WHERE id = :id") suspend fun setIntervalAvgHr(id: String, avgHr: Int?)
    @Query("UPDATE interval_logs SET watts = :watts WHERE id = :id") suspend fun setIntervalWatts(id: String, watts: Int?)
    @Query("DELETE FROM interval_logs WHERE sessionId = :sessionId") suspend fun deleteIntervalLogsFor(sessionId: String)

    // heart rate rows
    @Query("SELECT * FROM session_hr WHERE sessionId = :sessionId") suspend fun sessionHr(sessionId: String): SessionHr?
    @Query("SELECT * FROM session_hr WHERE sessionId = :sessionId") fun sessionHrFlow(sessionId: String): Flow<SessionHr?>
    @Query("SELECT * FROM session_hr") suspend fun sessionHrOnce(): List<SessionHr>
    @Query("SELECT * FROM session_hr") fun allSessionHr(): Flow<List<SessionHr>>
    @Upsert suspend fun upsertSessionHr(row: SessionHr)
    @Upsert suspend fun upsertSessionHrs(list: List<SessionHr>)
    @Query("DELETE FROM session_hr WHERE sessionId = :sessionId") suspend fun deleteSessionHr(sessionId: String)
    @Query("DELETE FROM session_hr") suspend fun clearSessionHr()

    @Query("SELECT id FROM exercises WHERE modalityId = 'swim' AND kind = 'cardio'")
    suspend fun swimExerciseIds(): List<String>

    @Query("SELECT s.id FROM sessions s JOIN exercises e ON s.exerciseId = e.id " +
        "WHERE s.itemType = 'cardio' AND e.kind = 'cardio' AND e.modalityId = 'swim'")
    fun swimSessionIds(): Flow<List<String>>

    @Transaction suspend fun previewRecovery(zone: ZoneId, now: Long, generation: Long): HeartRecoveryPlan =
        recoveryPlan(sessionsOnce(), sessionHrOnce(), swimExerciseIds().toSet(), zone, now, generation)

    @Transaction suspend fun commitRecovery(
        plan: HeartRecoveryPlan, rows: List<SessionHr>, failed: Set<String>, zone: () -> ZoneId, clocks: Clocks,
        generation: () -> Long, checkAccess: suspend () -> Unit,
    ): HeartRecoveryResult {
        val stale = HeartRecoveryResult(0, 0, plan.workouts.size)
        if (plan.generation != generation() || plan.zone != zone()) return stale
        val current = previewRecovery(zone(), clocks.wallMs(), generation()).workouts.associateBy { it.session.id }
        val approved = plan.workouts.filter { current[it.session.id] == it }.associateBy { it.session.id }
        val accepted = rows.filter { row ->
            val work = approved[row.sessionId] ?: return@filter false
            work.range == HrRange(row.fromMs, row.toMs) &&
                row.sampleCount > 0 && row.samples.isNotEmpty() && validFileHr(row) &&
                row.miFitness == work.previous?.miFitness && row.earlier == work.previous?.earlier
        }
        checkAccess()
        if (plan.generation != generation() || plan.zone != zone()) return stale
        val rejected = rows.count { it.sessionId in approved } - accepted.size
        val result = HeartRecoveryResult(
            accepted.size, failed.count { it in approved } + rejected, plan.workouts.size - approved.size,
        )
        if (accepted.isEmpty()) return result
        for (row in accepted) {
            if (approved.getValue(row.sessionId).session.timedFrom == null) {
                check(setSessionRangeIfNone(row.sessionId, row.fromMs, row.toMs) == 1)
            }
        }
        upsertSessionHrs(accepted)
        checkAccess()
        check(plan.generation == generation() && plan.zone == zone())
        return result
    }

    @Query("SELECT * FROM session_hr WHERE miFitness IS NOT NULL AND state != 'off'")
    suspend fun miFitnessRows(): List<SessionHr>

    @Transaction suspend fun previewMiFitness(input: List<MiWorkout>, zone: ZoneId, now: Long, generation: Long): MiPreview =
        planMiFitness(input, sessionsOnce(), swimExerciseIds().toSet(), sessionHrOnce(), zone, now, generation)

    @Transaction suspend fun importMiFitness(
        preview: MiPreview, zone: () -> ZoneId, clocks: Clocks, generation: () -> Long,
    ): Boolean {
        val now = clocks.wallMs()
        val current = previewMiFitness(preview.input, zone(), now, generation())
        if (current.generation != preview.generation || current.zone != preview.zone ||
            current.items != preview.items || current.previous != preview.previous) return false
        val ready = current.items.filter { it.state == MiMatchState.READY }
        if (ready.isEmpty()) return false
        val rows = ready.map { item ->
            val session = requireNotNull(item.session)
            val range = requireNotNull(recoveryRange(session, current.zone, now))
            val previous = current.previous[session.id]
            val row = previous ?: SessionHr(
                session.id, range.fromMs, range.toMs,
                if (fillDue(range.toMs, now)) HrState.WAITING else HrState.NONE,
                fetchedAt = now,
            )
            row.copy(miFitness = item.workout)
        }
        if (zone() != preview.zone || generation() != preview.generation) return false
        for (item in ready) {
            val session = requireNotNull(item.session)
            if (session.timedFrom == null) {
                check(item.workout.minutes.isNotEmpty())
                check(setSessionRangeIfNone(session.id, session.startedAt, requireNotNull(session.finishedAt)) == 1)
            }
        }
        upsertSessionHrs(rows)
        check(zone() == preview.zone && generation() == preview.generation)
        return true
    }

    /**
     * A read's [row], written only when [current] holds (the repository generation is the one the read began with), the
     * session exists, its range ([hrWindow]) in the [zone] read in this transaction is the range read, and its row is
     * still [from], including any supplemental readings saved since the last fetch. Returns whether it wrote.
     */
    @Transaction suspend fun commitSessionHr(
        row: SessionHr, from: SessionHr?, zone: () -> ZoneId, target: Session?, current: () -> Boolean,
    ): Boolean {
        if (!current()) return false
        val session = session(row.sessionId) ?: return false
        if (target != null) {
            if (session != target) return false
            if (session.itemType == ItemType.CARDIO && session.exerciseId !in swimExerciseIds()) return false
        }
        if (hrWindow(session, zone()) != HrRange(row.fromMs, row.toMs)) return false
        if (sessionHr(row.sessionId) != from || !current()) return false
        upsertSessionHr(row)
        return true
    }

    /**
     * Deletes [seen] while it is still the session's row, not `off`, and not for the session's range in the [zone] read in
     * this transaction.
     */
    @Transaction suspend fun deleteStaleSessionHr(seen: SessionHr, zone: () -> ZoneId): Boolean {
        val row = sessionHr(seen.sessionId) ?: return false
        if (row != seen || row.state == HrState.OFF) return false
        val range = session(seen.sessionId)?.let { hrWindow(it, zone()) }
        if (range == HrRange(row.fromMs, row.toMs)) return false
        deleteSessionHr(seen.sessionId)
        return true
    }

    /**
     * "Remove": the session's row becomes `off` with no sample and no value, for the session's range in the [zone] read in
     * this transaction (else the row's own), with a `fetchedAt` later than the old one. No row and no range, or no
     * session: nothing is written.
     */
    @Transaction suspend fun removeSessionHr(sessionId: String, zone: () -> ZoneId, now: Long): Boolean {
        val session = session(sessionId) ?: return false
        val row = sessionHr(sessionId)
        val range = hrWindow(session, zone()) ?: row?.let { HrRange(it.fromMs, it.toMs) } ?: return false
        upsertSessionHr(SessionHr(sessionId, range.fromMs, range.toMs, HrState.OFF, fetchedAt = laterThan(row, now)))
        return true
    }

    // the band's live heart rate values
    /** One band value, written only while its session exists, finished or not; a time the session already has is ignored. */
    @Query(
        "INSERT OR IGNORE INTO band_hr (sessionId, timeMs, bpm) SELECT :sessionId, :timeMs, :bpm " +
            "WHERE EXISTS (SELECT 1 FROM sessions WHERE id = :sessionId)"
    )
    suspend fun recordBandHr(sessionId: String, timeMs: Long, bpm: Int)
    @Query("SELECT * FROM band_hr WHERE timeMs >= :fromMs AND timeMs < :toMs ORDER BY timeMs, sessionId") suspend fun bandHrIn(fromMs: Long, toMs: Long): List<BandHr>
    @Query("SELECT * FROM band_hr ORDER BY sessionId, timeMs") suspend fun bandHrOnce(): List<BandHr>
    @Query("DELETE FROM band_hr WHERE sessionId = :sessionId") suspend fun deleteBandHr(sessionId: String)
    @Query("DELETE FROM band_hr") suspend fun clearBandHr()

    // bodyweight
    @Query("SELECT * FROM bodyweights ORDER BY date") fun bodyweights(): Flow<List<Bodyweight>>
    @Query("SELECT * FROM bodyweights") suspend fun bodyweightsOnce(): List<Bodyweight>
    @Upsert suspend fun upsert(bw: Bodyweight)
    @Upsert suspend fun upsertBodyweights(list: List<Bodyweight>)

    // plan
    @Query("SELECT * FROM week_plan ORDER BY weekday") fun weekPlan(): Flow<List<WeekPlan>>
    @Query("SELECT * FROM week_plan") suspend fun weekPlanOnce(): List<WeekPlan>
    @Upsert suspend fun upsert(plan: WeekPlan)
    @Upsert suspend fun upsertWeekPlan(list: List<WeekPlan>)
    @Query("SELECT * FROM day_overrides") fun overrides(): Flow<List<DayOverride>>
    @Query("SELECT * FROM day_overrides") suspend fun overridesOnce(): List<DayOverride>
    @Upsert suspend fun upsert(o: DayOverride)
    @Upsert suspend fun upsertOverrides(list: List<DayOverride>)
    @Query("DELETE FROM day_overrides WHERE date = :date") suspend fun deleteOverride(date: String)
    /**
     * Changes a weekday in the template. Past dates of that weekday first get auto overrides with the old value, so
     * history keeps its plan. Read and written in one transaction: a dated change saved meanwhile stays as it is.
     */
    @Transaction suspend fun saveWeekPlan(weekday: Int, itemType: String, itemId: String?, today: LocalDate) {
        val old = weekPlanOnce().find { it.weekday == weekday }
        if ((old?.itemType ?: ItemType.REST) == itemType && old?.itemId == itemId) return
        val overrides = overridesOnce()
        val first = PlanRules.freezeFrom(sessionsOnce().map { it.date } + stretchSessionsOnce().map { it.date } + bodyweightsOnce().map { it.date } + windowDaysOnce().map { it.date } + overrides.map { it.date }, today)
        val frozen = PlanRules.datesToFreeze(weekday, first, today, overrides.map { it.date }.toSet()).map { DayOverride(it.iso(), old?.itemType ?: ItemType.REST, old?.itemId, auto = true) }
        upsertOverrides(frozen); upsert(WeekPlan(weekday, itemType, itemId))
    }
    /** Two dates trade what they hold, each resolved from the plan as stored in the same transaction. */
    @Transaction suspend fun swapDays(a: LocalDate, b: LocalDate) {
        val data = KhonRepository.PlanData(weekPlanOnce(), overridesOnce(), programsOnce(), exercisesOnce())
        val ia = data.itemFor(a); val ib = data.itemFor(b)
        upsert(DayOverride(a.iso(), ib.itemType, ib.program?.id ?: ib.cardio?.id))
        upsert(DayOverride(b.iso(), ia.itemType, ia.program?.id ?: ia.cardio?.id))
    }

    // stretching: every write from the stretch, routine, window and player paths is one of the commands below. Each
    // reads what it checks inside its own transaction (or is one statement) and writes nothing when its row is gone.
    @Query("SELECT * FROM stretches ORDER BY name") fun stretches(): Flow<List<Stretch>>
    @Query("SELECT * FROM stretches") suspend fun stretchesOnce(): List<Stretch>
    @Query("SELECT * FROM stretches WHERE id = :id") suspend fun stretch(id: String): Stretch?
    @Upsert suspend fun upsert(s: Stretch)
    @Upsert suspend fun upsertStretches(list: List<Stretch>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertStretch(s: Stretch): Long
    @Query("DELETE FROM stretches WHERE id = :id") suspend fun deleteStretch(id: String)
    @Query("SELECT COUNT(*) FROM routine_stretches WHERE stretchId = :id") suspend fun routineUseCount(id: String): Int
    @Query("SELECT * FROM stretch_routines ORDER BY sortOrder, id") fun stretchRoutines(): Flow<List<StretchRoutine>>
    @Query("SELECT * FROM stretch_routines") suspend fun stretchRoutinesOnce(): List<StretchRoutine>
    @Query("SELECT * FROM stretch_routines WHERE id = :id") suspend fun stretchRoutine(id: String): StretchRoutine?
    @Upsert suspend fun upsert(r: StretchRoutine)
    @Upsert suspend fun upsertStretchRoutines(list: List<StretchRoutine>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertStretchRoutine(r: StretchRoutine): Long
    @Query("UPDATE stretch_routines SET active = (id = :id)") suspend fun setActiveRoutine(id: String)
    @Query("UPDATE stretch_routines SET active = 0 WHERE id = :id") suspend fun clearRoutineActive(id: String)
    /** [id] alone active, or none when null: the import's one routine-mark write. */
    @Query("UPDATE stretch_routines SET active = (id IS :id)") suspend fun setOnlyActiveRoutine(id: String?)
    @Query("SELECT id FROM stretch_routines WHERE active = 1 ORDER BY sortOrder, id LIMIT 1") suspend fun firstActiveRoutineId(): String?
    @Query("SELECT COALESCE(MAX(sortOrder) + 1, 0) FROM stretch_routines") suspend fun nextRoutineOrder(): Int
    @Query("DELETE FROM stretch_routines WHERE id = :id") suspend fun deleteStretchRoutine(id: String)
    @Query("SELECT * FROM routine_stretches ORDER BY sortOrder, id") fun routineStretches(): Flow<List<RoutineStretch>>
    @Query("SELECT * FROM routine_stretches") suspend fun routineStretchesOnce(): List<RoutineStretch>
    @Query("SELECT * FROM routine_stretches WHERE id = :id") suspend fun routineStretch(id: String): RoutineStretch?
    @Query("SELECT * FROM routine_stretches WHERE routineId = :routineId ORDER BY sortOrder, id") suspend fun routineStretchesFor(routineId: String): List<RoutineStretch>
    @Upsert suspend fun upsert(rs: RoutineStretch)
    @Upsert suspend fun upsertRoutineStretches(list: List<RoutineStretch>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertRoutineStretch(rs: RoutineStretch): Long
    @Query("SELECT COALESCE(MAX(sortOrder) + 1, 0) FROM routine_stretches WHERE routineId = :routineId") suspend fun nextRoutineStretchOrder(routineId: String): Int
    @Query("UPDATE routine_stretches SET sortOrder = :sortOrder WHERE id = :id") suspend fun setRoutineStretchOrder(id: String, sortOrder: Int)
    @Query("DELETE FROM routine_stretches WHERE routineId = :routineId") suspend fun deleteRoutineStretchesFor(routineId: String)
    /** Routine rows whose routine or stretch is gone: an import drops them, so no screen shows a row it cannot run. */
    @Query("DELETE FROM routine_stretches WHERE routineId NOT IN (SELECT id FROM stretch_routines) OR stretchId NOT IN (SELECT id FROM stretches)")
    suspend fun deleteOrphanRoutineStretches()
    @Query("SELECT * FROM stretch_sessions ORDER BY date DESC, startedAt DESC") fun stretchSessions(): Flow<List<StretchSession>>
    @Query("SELECT * FROM stretch_sessions") suspend fun stretchSessionsOnce(): List<StretchSession>
    @Upsert suspend fun upsertStretchSessions(list: List<StretchSession>)
    @Query("DELETE FROM stretch_sessions WHERE id = :id") suspend fun deleteStretchSession(id: String)

    /** A new stretch from the editor; refused (false) when the name is blank or the id is taken. */
    @Transaction suspend fun createStretch(s: Stretch): Boolean = s.name.isNotBlank() && insertStretch(s) != -1L
    /** The stretch editor's Done: the fields changed from [opened] to [edited] onto the row as it is now ([mergeStretchEdits]); a deleted stretch writes nothing. */
    @Transaction suspend fun saveStretchEdits(opened: Stretch, edited: Stretch) {
        val current = stretch(edited.id) ?: return
        upsert(mergeStretchEdits(current, opened, edited))
    }
    /** Deletes a custom stretch that no routine row uses, checked in the same transaction; returns whether it was not refused. */
    @Transaction suspend fun deleteStretchIfUnused(id: String): Boolean {
        val s = stretch(id)
        if (s?.builtin == true || routineUseCount(id) > 0) return false
        deleteStretch(id)
        return true
    }
    /**
     * A new routine after the others in order, the only active one when [StretchRoutine.active], with its first routine
     * row ([rowId]) when [firstStretchId] is given. That stretch gone: nothing is written and the answer is false. An id
     * that exists already writes nothing (a replay of the same create).
     */
    @Transaction suspend fun createRoutine(r: StretchRoutine, firstStretchId: String?, rowId: String?): Boolean {
        if (firstStretchId != null && stretch(firstStretchId) == null) return false
        if (insertStretchRoutine(r.copy(sortOrder = nextRoutineOrder())) == -1L) return true
        if (r.active) setActiveRoutine(r.id)
        if (firstStretchId != null) insertRoutineStretch(RoutineStretch(rowId ?: newId(), r.id, firstStretchId, 0))
        return true
    }
    /**
     * "+" on Stretching: a routine named [NEW_ROUTINE_NAME] after the others in order, with no stretches. It is the only
     * active one when no routine exists yet, read here and not from a screen's list. An id that exists writes nothing.
     */
    @Transaction suspend fun createNewRoutine(id: String) {
        val first = stretchRoutinesOnce().isEmpty()
        if (insertStretchRoutine(StretchRoutine(id, NEW_ROUTINE_NAME, active = first, sortOrder = nextRoutineOrder())) == -1L) return
        if (first) setActiveRoutine(id)
    }
    @Query("UPDATE stretch_routines SET name = :name WHERE id = :id") suspend fun setRoutineName(id: String, name: String)
    /** On: the only active routine. Off: that routine alone loses the mark, so none may be active. A deleted routine changes nothing. */
    @Transaction suspend fun setRoutineActive(id: String, on: Boolean) {
        if (stretchRoutine(id) == null) return
        if (on) setActiveRoutine(id) else clearRoutineActive(id)
    }
    /** A routine with its stretch rows: all or nothing. */
    @Transaction suspend fun deleteRoutineWithStretches(id: String) { deleteRoutineStretchesFor(id); deleteStretchRoutine(id) }
    /** A stretch added at the end of a routine, the order read here; nothing when the routine or the stretch is gone. */
    @Transaction suspend fun addRoutineStretch(routineId: String, stretchId: String, rowId: String) {
        if (stretchRoutine(routineId) == null || stretch(stretchId) == null) return
        insertRoutineStretch(RoutineStretch(rowId, routineId, stretchId, nextRoutineStretchOrder(routineId)))
    }
    @Query("UPDATE routine_stretches SET seconds = :seconds WHERE id = :id") suspend fun setRoutineStretchSeconds(id: String, seconds: Int?)
    /**
     * Moves a routine row one place up or down in its routine's stored order (sortOrder, then id): it swaps sortOrder
     * with its neighbour now, not the one the screen showed. Rows that share a sortOrder are first numbered from 0, so
     * the swap always changes the order. No neighbour, or the row gone: nothing.
     */
    @Transaction suspend fun moveRoutineStretch(id: String, up: Boolean) {
        val row = routineStretch(id) ?: return
        var rows = routineStretchesFor(row.routineId)
        val i = rows.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in rows.indices) return
        if (rows.distinctBy { it.sortOrder }.size < rows.size) {
            rows.forEachIndexed { k, r -> setRoutineStretchOrder(r.id, k) }
            rows = rows.mapIndexed { k, r -> r.copy(sortOrder = k) }
        }
        setRoutineStretchOrder(rows[i].id, rows[j].sortOrder)
        setRoutineStretchOrder(rows[j].id, rows[i].sortOrder)
    }
    @Query("DELETE FROM routine_stretches WHERE id = :id") suspend fun removeRoutineStretch(id: String)
    /** A run's result, written once: a replay of the same session id never overwrites or re-creates a changed row. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun recordStretchSession(s: StretchSession)

    // eating window: the settings row (id 1) is created with defaults when missing, then each setting writes its column
    @Query("SELECT * FROM eating_window WHERE id = 1") fun eatingWindow(): Flow<EatingWindow?>
    @Query("SELECT * FROM eating_window WHERE id = 1") suspend fun eatingWindowOnce(): EatingWindow?
    @Upsert suspend fun upsert(w: EatingWindow)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEatingWindowIfMissing(w: EatingWindow = EatingWindow())
    @Query("UPDATE eating_window SET enabled = :on WHERE id = 1") suspend fun setWindowEnabledColumn(on: Boolean)
    @Query("UPDATE eating_window SET remindBeforeMin = :min WHERE id = 1") suspend fun setWindowRemindColumn(min: Int)
    @Query("UPDATE eating_window SET startMinute = :m WHERE id = 1") suspend fun setWindowStartColumn(m: Int)
    @Query("UPDATE eating_window SET endMinute = :m WHERE id = 1") suspend fun setWindowEndColumn(m: Int)
    @Transaction suspend fun setWindowEnabled(on: Boolean) { insertEatingWindowIfMissing(); setWindowEnabledColumn(on) }
    @Transaction suspend fun setWindowRemind(min: Int) { insertEatingWindowIfMissing(); setWindowRemindColumn(min) }
    /** The opening time, written only when it stays at least an hour before the stored closing time; returns whether it did. */
    @Transaction suspend fun setWindowStart(m: Int): Boolean {
        insertEatingWindowIfMissing()
        if (m !in EatingWindowRules.startRange(eatingWindowOnce()!!.endMinute)) return false
        setWindowStartColumn(m)
        return true
    }
    /** The closing time, written only when it stays at least an hour after the stored opening time and before midnight. */
    @Transaction suspend fun setWindowEnd(m: Int): Boolean {
        insertEatingWindowIfMissing()
        if (m !in EatingWindowRules.endRange(eatingWindowOnce()!!.startMinute)) return false
        setWindowEndColumn(m)
        return true
    }
    @Query("SELECT * FROM window_days ORDER BY date") fun windowDays(): Flow<List<WindowDay>>
    @Query("SELECT * FROM window_days") suspend fun windowDaysOnce(): List<WindowDay>
    @Query("SELECT * FROM window_days WHERE date = :date") suspend fun windowDay(date: String): WindowDay?
    @Upsert suspend fun upsert(d: WindowDay)
    @Upsert suspend fun upsertWindowDays(list: List<WindowDay>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertWindowDayIfMissing(d: WindowDay)
    @Query("UPDATE window_days SET openedAt = :at, closedAt = NULL WHERE date = :date") suspend fun setWindowOpened(date: String, at: Long)
    @Query("UPDATE window_days SET closedAt = :at WHERE date = :date") suspend fun setWindowClosed(date: String, at: Long)
    // Open now and Close now write their own columns onto the day row as it is now: a note or an import stays.
    @Transaction suspend fun openWindowNow(date: String, now: Long) { insertWindowDayIfMissing(WindowDay(date)); setWindowOpened(date, now) }
    @Transaction suspend fun closeWindowNow(date: String, now: Long) { insertWindowDayIfMissing(WindowDay(date)); setWindowClosed(date, now) }

    // wipe
    @Query("DELETE FROM stretches") suspend fun clearStretches()
    @Query("DELETE FROM stretch_routines") suspend fun clearStretchRoutines()
    @Query("DELETE FROM routine_stretches") suspend fun clearRoutineStretches()
    @Query("DELETE FROM stretch_sessions") suspend fun clearStretchSessions()
    @Query("DELETE FROM eating_window") suspend fun clearEatingWindow()
    @Query("DELETE FROM window_days") suspend fun clearWindowDays()
    @Query("DELETE FROM exercises") suspend fun clearExercises()
    @Query("DELETE FROM modalities") suspend fun clearModalities()
    @Query("DELETE FROM programs") suspend fun clearPrograms()
    @Query("DELETE FROM blocks") suspend fun clearBlocks()
    @Query("DELETE FROM block_exercises") suspend fun clearBlockExercises()
    @Query("DELETE FROM sessions") suspend fun clearSessions()
    @Query("DELETE FROM set_logs") suspend fun clearSetLogs()
    @Query("DELETE FROM interval_logs") suspend fun clearIntervalLogs()
    @Query("DELETE FROM bodyweights") suspend fun clearBodyweights()
    @Query("DELETE FROM week_plan") suspend fun clearWeekPlan()
    @Query("DELETE FROM day_overrides") suspend fun clearOverrides()

    // seeds: each check runs in the transaction that writes, so data saved meanwhile is never seeded over
    @Transaction suspend fun seedIfEmpty() { if (programsOnce().isEmpty() && exercisesOnce().isEmpty()) Seed.apply(this); seedStretchesIfEmpty() }
    /** Older installs have no stretches yet; the routine arrives on first start after the update. */
    @Transaction suspend fun seedStretchesIfEmpty() { if (stretchesOnce().isEmpty()) Seed.applyStretches(this) }
    /** Wipe and built-in data: all or nothing, so a failed reset keeps the old data. [inside] runs first in the transaction. */
    @Transaction suspend fun resetToSeed(inside: () -> Unit = {}) { inside(); clearAll(); Seed.apply(this); Seed.applyStretches(this) }

    @Query("SELECT id FROM programs WHERE active = 1 ORDER BY sortOrder, name LIMIT 1") suspend fun firstActiveProgramId(): String?
    @Query("SELECT id FROM programs ORDER BY sortOrder, name LIMIT 1") suspend fun firstProgramId(): String?

    /**
     * A backup written in one transaction, after a wipe when [replace]. Afterwards exactly one program is active when
     * any exists: a merge keeps this phone's active program and clears the mark on imported ones; a replace (or a
     * merge onto a phone with none) takes the backup's first active program in list order, else the first program.
     * Routines: at most one is active, picked before any write. A merge onto a phone with routines keeps this phone's
     * active routine, or none when none is active; a replace, or a merge onto a phone with no routine, takes the backup's
     * first active routine by sortOrder, id, else none. One statement after every write (the seed too) marks only that
     * one. Routine rows whose routine or stretch is missing go, and the eating-window settings row exists afterwards.
     * Stretch sessions take the backup's rows, the one overwrite of a recorded session. [inside] runs first in the
     * transaction.
     *
     * Clock facts: no session takes the file's anchor ([importedSession]). Replace takes every other value of the file.
     * Merge keeps the local unit: an existing session keeps its range, anchor, run numbers, and linked ids, an existing
     * set its stamp, an existing round its times, and an existing session its heart rate row; then a session whose
     * [boundsChanged] loses its range and round times, and a set that is not done loses its stamp. Heart rate rows come
     * only with sessions new to this database, and only valid ones ([importedHr]).
     */
    @Transaction suspend fun importBackup(b: Backup, replace: Boolean, inside: () -> Unit = {}) {
        inside()
        val kept = if (replace) null else firstActiveProgramId()
        val backupRoutine = b.stretchRoutines.filter { it.active }.minWithOrNull(compareBy({ it.sortOrder }, { it.id }))?.id
        val routineWinner = if (!replace && stretchRoutinesOnce().isNotEmpty()) firstActiveRoutineId() else backupRoutine
        val localSessions = if (replace) emptyMap() else sessionsOnce().associateBy { it.id }
        val localSets = if (replace) emptyMap() else allSetLogsOnce().associateBy { it.id }
        val localRounds = if (replace) emptyMap() else intervalLogsOnce().associateBy { it.id }
        if (replace) clearAll()
        upsertModalities(b.modalities); upsertExercises(b.exercises); upsertPrograms(b.programs); upsertBlocks(b.blocks)
        upsertBlockExercises(b.blockExercises)
        upsertSessions(b.sessions.map { importedSession(localSessions[it.id], it) })
        upsertSetLogs(if (replace) b.setLogs else b.setLogs.map { mergedSet(localSets[it.id], it) })
        upsertIntervalLogs(if (replace) b.intervalLogs else b.intervalLogs.map { mergedRound(localRounds[it.id], it) })
        b.sessions.forEach { f -> localSessions[f.id]?.let { if (boundsChanged(it, f)) clearRoundTimes(f.id) } }
        val newSessions = b.sessions.filter { it.id !in localSessions }.associateBy { it.id }
        val incoming = importedHr(b.sessionHr, newSessions.keys)
        val swims = if (incoming.any { it.miFitness != null }) swimExerciseIds().toSet() else emptySet()
        val checked = incoming.map { row -> row.validateSupplement(newSessions.getValue(row.sessionId), swims) }
        val existing = if (replace || checked.none { it.miFitness != null }) emptyList() else miFitnessRows()
        upsertSessionHrs(withoutConflictingMinutes(checked, existing))
        upsertBodyweights(b.bodyweights); upsertWeekPlan(b.weekPlan); upsertOverrides(b.overrides)
        upsertStretches(b.stretches); upsertStretchRoutines(b.stretchRoutines); upsertRoutineStretches(b.routineStretches)
        upsertStretchSessions(b.stretchSessions); b.eatingWindow?.let { upsert(it) }; upsertWindowDays(b.windowDays)
        if (replace && stretchesOnce().isEmpty()) Seed.applyStretches(this)
        (kept ?: firstActiveProgramId() ?: firstProgramId())?.let { setActiveProgram(it) }
        setOnlyActiveRoutine(routineWinner)
        deleteOrphanRoutineStretches()
        insertEatingWindowIfMissing()
    }

    /** Every table read in one transaction, so a backup never holds half of a write that landed while it was read. */
    @Transaction suspend fun backupSnapshot(): Backup = Backup(
        exercises = exercisesOnce(), modalities = modalitiesOnce(), programs = programsOnce(), blocks = blocksOnce(),
        blockExercises = blockExercisesOnce(), sessions = sessionsOnce(), setLogs = allSetLogsOnce(), intervalLogs = intervalLogsOnce(),
        bodyweights = bodyweightsOnce(), weekPlan = weekPlanOnce(), overrides = overridesOnce(),
        stretches = stretchesOnce(), stretchRoutines = stretchRoutinesOnce(), routineStretches = routineStretchesOnce(),
        stretchSessions = stretchSessionsOnce(), eatingWindow = eatingWindowOnce(), windowDays = windowDaysOnce(),
        sessionHr = sessionHrOnce(),
    )

    @Transaction
    suspend fun clearAll() {
        clearSetLogs(); clearIntervalLogs(); clearSessionHr(); clearBandHr(); clearSessions(); clearBlockExercises(); clearBlocks(); clearPrograms()
        clearExercises(); clearModalities(); clearBodyweights(); clearWeekPlan(); clearOverrides()
        clearRoutineStretches(); clearStretchSessions(); clearStretchRoutines(); clearStretches(); clearEatingWindow(); clearWindowDays()
    }
}
