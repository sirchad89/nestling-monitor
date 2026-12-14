package local.nestling

import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w375dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class FullScreenTest {
    @get:Rule val compose=createAndroidComposeRule<Home>()

    private fun find(view:View):TextureView?{
        if(view is TextureView)return view
        if(view is ViewGroup)for(i in 0 until view.childCount){
            find(view.getChildAt(i))?.let{return it}
        }
        return null
    }

    @Test fun previewAndFullScreenShareOneTextureView(){
        val service=Robolectric.buildService(Monitor::class.java).create()
        try {
            compose.runOnIdle { State.service=service.get() }
            val original=compose.runOnIdle {checkNotNull(find(compose.activity.window.decorView))}
            val width=original.width
            assertTrue(width>0)
            val surface=State.screen
            compose.runOnIdle {State.status="Live";State.image=true}
            repeat(4){i->
                compose.onNodeWithContentDescription("Save photo").assertExists()
                compose.onNodeWithContentDescription("Record video with camera audio").assertExists()
                compose.onNodeWithContentDescription("Toggle full screen").performClick()
                compose.runOnIdle {
                    val current=checkNotNull(find(compose.activity.window.decorView))
                    assertSame(original,current)
                    assertSame(surface,State.screen)
                    assertTrue(State.image)
                    assertEquals("Live",State.status)
                    if(i%2==0)assertTrue(current.width>width) else assertEquals(width,current.width)
                }
            }
        }finally{compose.runOnIdle{service.destroy()}}
    }
}
