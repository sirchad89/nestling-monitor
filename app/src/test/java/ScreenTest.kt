package local.nestling

import android.graphics.*
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], qualifiers="w375dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @Test fun removingTaskStopsMonitoringService(){
        val app=RuntimeEnvironment.getApplication()
        val component=android.content.ComponentName(app,Monitor::class.java)
        val service=app.packageManager.getServiceInfo(component,0)
        assertTrue(service.flags and android.content.pm.ServiceInfo.FLAG_STOP_WITH_TASK != 0)
    }

    @Test fun pictureInPictureKeepsVideoRequestedWhilePaused(){
        val controller=Robolectric.buildActivity(Home::class.java).setup()
        val activity=controller.get()
        val main=Shadows.shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(350))
        activity.onPictureInPictureModeChanged(true,activity.resources.configuration)
        controller.pause()
        main.idleFor(Duration.ofMillis(200))
        assertTrue(State.wantsPicture)
        assertFalse(State.image)
        activity.onPictureInPictureModeChanged(false,activity.resources.configuration)
        controller.resume()
        main.idleFor(Duration.ofMillis(200))
        assertTrue(State.wantsPicture)
        controller.pause().stop().destroy()
        assertFalse(State.wantsPicture)
    }

    @Test fun disablingBackgroundRequestsServiceStopOnLeave(){
        val controller=Robolectric.buildActivity(Home::class.java).setup()
        val activity=controller.get()
        val app=Shadows.shadowOf(activity.application)
        State.change(activity,Options(background=false))
        controller.pause().stop()
        assertEquals(Monitor::class.java.name,app.nextStoppedService?.component?.className)
        assertFalse(State.wantsPicture)
        controller.destroy()
    }

    @Test fun backgroundListeningDoesNotRequestServiceStopOnLeave(){
        val controller=Robolectric.buildActivity(Home::class.java).setup()
        val activity=controller.get()
        State.change(activity,Options(background=true))
        controller.pause().stop()
        assertNull(Shadows.shadowOf(activity.application).nextStoppedService)
        assertFalse(State.wantsPicture)
        controller.destroy()
    }

    @Test fun backgroundReleasesPictureAndReturnRequestsFreshVideo(){
        val controller=Robolectric.buildActivity(Home::class.java).setup()
        val main=Shadows.shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(350))
        assertTrue(State.wantsPicture)
        controller.pause().stop()
        main.idleFor(Duration.ofMillis(150))
        assertFalse(State.wantsPicture)
        assertFalse(State.image)
        controller.restart().start().resume().visible()
        main.idleFor(Duration.ofMillis(350))
        assertTrue(State.wantsPicture)
        assertFalse(State.image)
        controller.pause().stop().destroy()
    }
    @Test fun preferencesSurviveRelaunchWithoutRestoringAnOldPicture(){
        val first=Robolectric.buildActivity(Home::class.java).setup()
        val main=Shadows.shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(300))
        assertEquals(Options(),State.options)
        val selected=Options(name="Test",mode=nestling.Mode.ON_SOUND,gain=.23f,alert=.87f,
            background=false,awake=true,sensitivity=.8f,loss=false,frozen=true)
        State.change(first.get(),selected)
        first.pause().stop().destroy()
        State.options=Options()
        val second=Robolectric.buildActivity(Home::class.java).setup()
        main.idleFor(Duration.ofMillis(300))
        assertEquals(selected,State.options)
        assertFalse(State.image)
        assertEquals("Stopped",State.status)
        assertFalse(State.options.background)
        second.pause().stop().destroy()
    }

    @Test fun launch(){
        val controller=Robolectric.buildActivity(Home::class.java).setup()
        assertEquals(0,controller.get().window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
        assertEquals("Stopped",State.status)
        assertFalse(State.image)
        controller.pause().stop().destroy()
    }
    @Config(qualifiers="w390dp-h900dp-xhdpi")
    @Test fun monitor(){render(false)}
    @Config(qualifiers="w390dp-h900dp-xhdpi")
    @Test fun settings(){render(true)}
    private fun render(settings:Boolean){
        State.warning=""
        val controller=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity=controller.get()
        activity.setContent {
            MaterialTheme(colors=darkColors(primary=light,secondary=sage,surface=panel,background=ink,onSurface=ivory,onBackground=ivory)){
                Surface(color=ink,modifier=Modifier.fillMaxSize()){
                    Column(Modifier.padding(horizontal=17.dp,vertical=12.dp)){
                        if(settings) Settings(Options(),{},{},"example")
                        else Dashboard(Options(),{},{},true,false)
                    }
                }
            }
        }
        val root=activity.findViewById<View>(android.R.id.content)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue(root.width>0 && root.height>0)
        val bmp=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val file=File("build/screens/"+(if(settings)"settings" else "monitor")+".png")
        file.parentFile!!.mkdirs()
        file.outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
        val pixels=IntArray(root.width*root.height)
        bmp.getPixels(pixels,0,root.width,0,0,root.width,root.height)
        assertTrue(pixels.count {Color.green(it)>140 && Color.red(it)<Color.green(it)} > 100)
        controller.pause().stop().destroy()
    }
}
