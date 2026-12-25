package dev.icode.mobile.data.assistant

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentPolicyIntent

/**
 * Single owner of the persisted [AgentPolicy] shared across Settings UI, assistant turns, and the
 * `agent_policy` backend capability (#69, #70, #71).
 */
internal class AgentPolicyCoordinator(
    private val preferences: SharedPreferences,
    private val stateHolder: ICodeStateHolder,
) {
    constructor(context: Context, stateHolder: ICodeStateHolder) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        stateHolder,
    )

    private val lock = Any()

    @Volatile
    var current: AgentPolicy = read()
        private set

    fun start() {
        publish(read())
    }

    fun handle(intent: AgentPolicyIntent) {
        when (intent) {
            is AgentPolicyIntent.SetCheckInSteps -> setCheckInSteps(intent.steps)
            is AgentPolicyIntent.SetSmartBatching -> setSmartBatching(intent.enabled)
        }
    }

    fun setCheckInSteps(steps: Int): AgentPolicy = synchronized(lock) {
        val clamped = AgentPolicy.clampCheckInSteps(steps)
        preferences.edit { putInt(KEY_CHECK_IN_STEPS, clamped) }
        publish(current.copy(checkInSteps = clamped))
    }

    fun setSmartBatching(enabled: Boolean): AgentPolicy = synchronized(lock) {
        preferences.edit { putBoolean(KEY_SMART_BATCHING, enabled) }
        publish(current.copy(smartBatching = enabled))
    }

    private fun read(): AgentPolicy = AgentPolicy(
        checkInSteps = AgentPolicy.clampCheckInSteps(
            preferences.getInt(KEY_CHECK_IN_STEPS, AgentPolicy.DEFAULT_CHECK_IN_STEPS),
        ),
        smartBatching = preferences.getBoolean(KEY_SMART_BATCHING, true),
    )

    private fun publish(next: AgentPolicy): AgentPolicy {
        current = next
        stateHolder.update { it.copy(agentPolicy = next) }
        return next
    }

    private companion object {
        const val PREFERENCES_NAME = "agent_policy"
        const val KEY_CHECK_IN_STEPS = "check_in_steps"
        const val KEY_SMART_BATCHING = "smart_batching"
    }
}
