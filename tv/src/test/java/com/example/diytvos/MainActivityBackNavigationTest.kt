package com.example.diytvos

import com.example.diytvos.MainActivity.BackAction
import com.example.diytvos.MainActivity.BackNavigationPolicy
import com.example.diytvos.MainActivity.BackState
import org.junit.Assert.assertEquals
import org.junit.Test

class MainActivityBackNavigationTest {

    @Test
    fun voiceOverlayHasHighestPriority() {
        val state = BackState(
            voiceOverlayShowing = true,
            aiOverlayShowing = true,
            controlPanelShowing = true,
            pickerLayerOpen = true,
            menuLayerOpen = true,
            widgetMoveActive = true,
            tileMoveActive = true,
            shelfFocused = true,
            switcherFocused = true,
            weatherCardFocused = true,
            folderMode = true
        )
        assertEquals(BackAction.DISMISS_VOICE_OVERLAY, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun aiOverlayOutranksControlPanelAndBelow() {
        val state = BackState(
            aiOverlayShowing = true,
            controlPanelShowing = true,
            pickerLayerOpen = true,
            menuLayerOpen = true,
            widgetMoveActive = true,
            tileMoveActive = true,
            folderMode = true
        )
        assertEquals(BackAction.DISMISS_AI_OVERLAY, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun controlPanelOutranksPickerMenuAndMoveModes() {
        val state = BackState(
            controlPanelShowing = true,
            pickerLayerOpen = true,
            menuLayerOpen = true,
            widgetMoveActive = true,
            tileMoveActive = true,
            folderMode = true
        )
        assertEquals(BackAction.DISMISS_CONTROL_PANEL, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun profilePickerClosesWhenMenuIsClosed() {
        val state = BackState(
            pickerLayerOpen = true,
            menuLayerOpen = false,
            widgetMoveActive = true,
            tileMoveActive = true,
            folderMode = true
        )
        assertEquals(BackAction.CLOSE_PROFILE_PICKER, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun menuLayerClosesBeforeProfilePickerWhenBothOpen() {
        val state = BackState(
            pickerLayerOpen = true,
            menuLayerOpen = true,
            widgetMoveActive = true,
            tileMoveActive = true,
            folderMode = true
        )
        assertEquals(BackAction.CLOSE_MENU, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun menuLayerClosesWhenOpenWithoutPicker() {
        val state = BackState(
            menuLayerOpen = true,
            widgetMoveActive = true,
            tileMoveActive = true,
            folderMode = true
        )
        assertEquals(BackAction.CLOSE_MENU, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun widgetMoveModeExitsBeforeTileMoveAndHeroFocus() {
        val state = BackState(
            widgetMoveActive = true,
            tileMoveActive = true,
            shelfFocused = true,
            folderMode = true
        )
        assertEquals(BackAction.END_WIDGET_MOVE, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun tileMoveModeExitsBeforeHeroFocusAndFolder() {
        val state = BackState(
            tileMoveActive = true,
            shelfFocused = true,
            switcherFocused = true,
            weatherCardFocused = true,
            folderMode = true
        )
        assertEquals(BackAction.END_TILE_MOVE, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun heroShelfMovesFocusToDock() {
        val state = BackState(shelfFocused = true, folderMode = true)
        assertEquals(BackAction.HERO_SHELF_FOCUS_DOCK, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun heroSwitcherMovesFocusToShelfOrDock() {
        val state = BackState(switcherFocused = true, weatherCardFocused = true, folderMode = true)
        assertEquals(BackAction.HERO_SWITCHER_FOCUS_SHELF_OR_DOCK, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun weatherCardMovesFocusBelowStatus() {
        val state = BackState(weatherCardFocused = true, folderMode = true)
        assertEquals(BackAction.HERO_WEATHER_FOCUS_BELOW_STATUS, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun folderModeExitsBeforeGoTop() {
        val state = BackState(folderMode = true)
        assertEquals(BackAction.EXIT_FOLDER, BackNavigationPolicy.resolveBackAction(state))
    }

    @Test
    fun defaultStateNavigatesToTop() {
        assertEquals(BackAction.GO_TOP, BackNavigationPolicy.resolveBackAction(BackState()))
    }
}
