package local.nestling

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.compose.setContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class RecordControlTest {
    @get:Rule val compose=createAndroidComposeRule<Home>()
    @Test fun tapShowsTimerAndIconOnlyStop(){
        val active=mutableStateOf(false)
        var tap=0L
        compose.runOnUiThread{compose.activity.setContent{
            androidx.compose.foundation.layout.Column{
                if(active.value)RecordingBadge("REC",tap)
                RecordControl(active.value,false,{tap=now();active.value=true},{active.value=false})
            }
        }}
        val record=compose.onNodeWithContentDescription("Record video with camera audio")
        record.performClick()
        record.assertDoesNotExist()
        compose.onNodeWithText("REC 00:00").assertIsDisplayed()
        compose.onNodeWithText("Stop").assertDoesNotExist()
        compose.onNodeWithContentDescription("Stop recording").assertIsDisplayed().assertWidthIsEqualTo(62.dp).performClick()
        compose.onNodeWithText("REC 00:00").assertDoesNotExist()
        record.assertExists()
    }
}
