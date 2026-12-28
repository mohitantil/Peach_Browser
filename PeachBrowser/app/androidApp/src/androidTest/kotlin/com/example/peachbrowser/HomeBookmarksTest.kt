package com.example.peachbrowser

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

class HomeBookmarksTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun scrollTo(text: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    @Test
    fun homeOpensSavedPagesHidesThemInPrivateAndFocusModesAndReflectsDeletion() {
        val vm = GlobalContext.get().get<BrowserViewModel>()
        val title = "Home bookmark test"
        val url = "about:blank"
        fun send(intent: BrowserIntent) = compose.runOnIdle { vm.processIntent(intent) }

        send(BrowserIntent.GoHome)
        send(BrowserIntent.SaveBookmark(url, title))
        compose.waitUntil(5_000) { vm.state.value.bookmarks.any { it.title == title } }
        scrollTo(title)
        compose.onNodeWithText(title).performClick()
        compose.runOnIdle { assertEquals(url, vm.state.value.currentUrl) }
        send(BrowserIntent.GoHome)

        send(BrowserIntent.ToggleFocusMode(true))
        compose.onNodeWithText("Focus mode").assertIsDisplayed()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.onNodeWithText("Manage").assertDoesNotExist()
        send(BrowserIntent.ToggleFocusMode(false))
        send(BrowserIntent.TogglePrivateMode(true))
        compose.onNodeWithText("Private browsing").assertIsDisplayed()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.onNodeWithText("Manage").assertDoesNotExist()
        send(BrowserIntent.TogglePrivateMode(false))

        scrollTo("Manage")
        compose.onNodeWithText("Manage").performClick()
        compose.onNodeWithContentDescription("Delete bookmark $title").performClick()
        compose.waitUntil(5_000) { vm.state.value.bookmarks.none { it.title == title } }
        compose.onNodeWithContentDescription("Back").performClick()
        scrollTo("Manage")
        compose.onNodeWithText(title).assertDoesNotExist()
    }
}
