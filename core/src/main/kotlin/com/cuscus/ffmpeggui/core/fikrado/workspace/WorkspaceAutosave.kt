package com.cuscus.ffmpeggui.core.fikrado.workspace

import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Saves the open production a moment after it stops changing, through the one
 * project store ([save]); a failed write leaves the project marked unsaved, so
 * switching and closing keep refusing until it is written.
 */
class WorkspaceAutosave(
    private val session: WorkspaceSession,
    private val save: suspend (ProductionProject) -> Unit,
    private val onError: (Throwable) -> Unit = {},
) {
    /** Writes the open production now if it has unsaved changes; false when the write failed. */
    suspend fun saveNow(): Boolean {
        val (project, revision) = session.pendingSave() ?: return true
        return try {
            save(project)
            session.markSaved(project.id.value, revision)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onError(failure)
            false
        }
    }

    /** Saves [delayMs] after the last change, for as long as [scope] lives. */
    fun start(scope: CoroutineScope, delayMs: Long = 600L): Job = scope.launch {
        session.state.collectLatest { active ->
            if (active?.dirty == true) {
                delay(delayMs)
                saveNow()
            }
        }
    }
}
