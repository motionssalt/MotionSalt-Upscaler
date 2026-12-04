package com.motionsalt.upscaler.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.motionsalt.upscaler.MainActivity
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class LaunchTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun cleanLaunchShowsOnboarding() {
        compose.onNodeWithText(compose.activity.getString(R.string.onb1_title))
            .assertIsDisplayed()
    }
}
