package com.example.diytvos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultHomePromptStateTest {

    @Test
    fun initialEligibleStatePermitsOnePrompt() {
        val state = DefaultHomePromptState.resolveInitialState(null, legacyAsked = false)
        assertEquals(DefaultHomePromptState.NOT_SHOWN, state)
        assertTrue(
            DefaultHomePromptState.shouldShowPrompt(
                state = state,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun repeatedResumeWhileDialogShowingDoesNotCreateDuplicates() {
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = DefaultHomePromptState.NOT_SHOWN,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = true,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun notNowPersistsDismissalAndSuppressesFuturePrompts() {
        val next = DefaultHomePromptState.onNegativeAction()
        assertEquals(DefaultHomePromptState.DISMISSED, next)
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = next,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun makeHomeScreenPersistsDecisionAndRequestsSettingsOnlyOnce() {
        val first = DefaultHomePromptState.onPositiveAction(DefaultHomePromptState.NOT_SHOWN)
        assertEquals(DefaultHomePromptState.SETTINGS_REQUESTED, first.nextState)
        assertTrue(first.shouldRequestSettings)

        val second = DefaultHomePromptState.onPositiveAction(first.nextState)
        assertEquals(DefaultHomePromptState.SETTINGS_REQUESTED, second.nextState)
        assertFalse(second.shouldRequestSettings)
    }

    @Test
    fun cancellationPersistsDismissal() {
        val next = DefaultHomePromptState.onCancelAction()
        assertEquals(DefaultHomePromptState.DISMISSED, next)
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = next,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun destructionBeforeInteractionDoesNotConsumePrompt() {
        val afterDestroy = DefaultHomePromptState.onActivityDestroyedBeforeDecision(
            DefaultHomePromptState.NOT_SHOWN
        )
        assertEquals(DefaultHomePromptState.NOT_SHOWN, afterDestroy)
        assertTrue(
            DefaultHomePromptState.shouldShowPrompt(
                state = afterDestroy,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun recreationWhileFinishingOrDestroyedPreventsPresentation() {
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = DefaultHomePromptState.NOT_SHOWN,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = true,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = DefaultHomePromptState.NOT_SHOWN,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = true,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun windowFocusLossAndNonInteractiveStatePreventPresentation() {
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = DefaultHomePromptState.NOT_SHOWN,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = false,
                isInteractive = true
            )
        )
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = DefaultHomePromptState.NOT_SHOWN,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = false
            )
        )
    }

    @Test
    fun windowFocusRestorationPermitsPresentationWhenEligible() {
        val state = DefaultHomePromptState.NOT_SHOWN
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = state,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = false,
                isInteractive = true
            )
        )
        assertTrue(
            DefaultHomePromptState.shouldShowPrompt(
                state = state,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun alreadyDefaultHomeSuppressesPrompt() {
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = DefaultHomePromptState.NOT_SHOWN,
                setupDone = true,
                isDefaultHome = true,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }

    @Test
    fun legacyDismissedPreferenceMigratesSafelyAndExplicitStateWins() {
        assertEquals(
            DefaultHomePromptState.DISMISSED,
            DefaultHomePromptState.resolveInitialState(null, legacyAsked = true)
        )
        assertEquals(
            DefaultHomePromptState.DISMISSED,
            DefaultHomePromptState.resolveInitialState("INVALID_VALUE", legacyAsked = true)
        )
        assertEquals(
            DefaultHomePromptState.SETTINGS_REQUESTED,
            DefaultHomePromptState.resolveInitialState("SETTINGS_REQUESTED", legacyAsked = true)
        )
        assertEquals(
            DefaultHomePromptState.NOT_SHOWN,
            DefaultHomePromptState.resolveInitialState("NOT_SHOWN", legacyAsked = true)
        )
    }

    @Test
    fun returningFromSettingsAfterDecisionDoesNotPromptAgain() {
        val stateAfterRequest = DefaultHomePromptState.onPositiveAction(
            DefaultHomePromptState.NOT_SHOWN
        ).nextState
        assertFalse(
            DefaultHomePromptState.shouldShowPrompt(
                state = stateAfterRequest,
                setupDone = true,
                isDefaultHome = false,
                isDialogShowing = false,
                isFinishing = false,
                isDestroyed = false,
                isResumed = true,
                hasWindowFocus = true,
                isInteractive = true
            )
        )
    }
}
