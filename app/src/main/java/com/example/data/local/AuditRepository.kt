package com.example.data.local

import kotlinx.coroutines.flow.Flow

class AuditRepository(private val sessionDao: SessionDao) {
    val sessions: Flow<List<ExecutionSessionEntity>> = sessionDao.observeSessions()
    val recentSteps: Flow<List<ActionStepEntity>> = sessionDao.observeRecentSteps()

    fun observeStepsForSession(sessionId: Long): Flow<List<ActionStepEntity>> =
        sessionDao.observeStepsForSession(sessionId)

    suspend fun startSession(
        goal: String,
        providerLabel: String,
        modelId: String,
        isDryRun: Boolean,
        isDemo: Boolean,
        source: String
    ): Long {
        return sessionDao.insertSession(
            ExecutionSessionEntity(
                goal = goal,
                providerLabel = providerLabel,
                modelId = modelId,
                isDryRun = isDryRun,
                isDemo = isDemo,
                source = source,
                finalOutcome = "RUNNING"
            )
        )
    }

    suspend fun completeSession(sessionId: Long, outcome: String) {
        sessionDao.updateSessionOutcome(sessionId, outcome, System.currentTimeMillis())
    }

    suspend fun recordStep(step: ActionStepEntity) {
        sessionDao.insertStep(step)
    }

    suspend fun purgeAllLogs() {
        sessionDao.clearAllSessions()
    }
}
