package com.example.diytvos

/**
 * Explicit persistence and eligibility state model for the first-time Default Home prompt.
 * Kept free of Android framework dependencies so transitions can be unit-tested on the JVM.
 */
enum class DefaultHomePromptState {
    NOT_SHOWN,
    DISMISSED,
    SETTINGS_REQUESTED;

    data class ActionOutcome(
        val nextState: DefaultHomePromptState,
        val shouldRequestSettings: Boolean
    )

    companion object {
        const val PREF_STATE = "default_home_prompt_state"
        const val LEGACY_KEY_ASKED = "asked_default_home"

        /**
         * Resolves the effective state from the new enum preference and the legacy boolean.
         * - Existing valid [PREF_STATE] values are preserved verbatim.
         * - When [PREF_STATE] is absent/invalid, a legacy `asked_default_home = true` migrates
         *   conservatively to [DISMISSED] so existing users who previously dismissed the prompt
         *   are not unexpectedly prompted again.
         */
        fun resolveInitialState(
            storedStateRaw: String?,
            legacyAsked: Boolean
        ): DefaultHomePromptState {
            if (!storedStateRaw.isNullOrBlank()) {
                entries.firstOrNull { it.name == storedStateRaw }?.let { return it }
            }
            return if (legacyAsked) DISMISSED else NOT_SHOWN
        }

        fun shouldShowPrompt(
            state: DefaultHomePromptState,
            setupDone: Boolean,
            isDefaultHome: Boolean,
            isDialogShowing: Boolean,
            isFinishing: Boolean,
            isDestroyed: Boolean,
            isResumed: Boolean,
            hasWindowFocus: Boolean,
            isInteractive: Boolean
        ): Boolean =
            state == NOT_SHOWN &&
                setupDone &&
                !isDefaultHome &&
                !isDialogShowing &&
                !isFinishing &&
                !isDestroyed &&
                isResumed &&
                hasWindowFocus &&
                isInteractive

        fun onPositiveAction(current: DefaultHomePromptState): ActionOutcome =
            if (current == NOT_SHOWN) {
                ActionOutcome(nextState = SETTINGS_REQUESTED, shouldRequestSettings = true)
            } else {
                ActionOutcome(nextState = current, shouldRequestSettings = false)
            }

        fun onNegativeAction(): DefaultHomePromptState = DISMISSED

        fun onCancelAction(): DefaultHomePromptState = DISMISSED

        fun onActivityDestroyedBeforeDecision(
            current: DefaultHomePromptState
        ): DefaultHomePromptState = current
    }
}
