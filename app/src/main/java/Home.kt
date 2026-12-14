package local.nestling

import android.app.PictureInPictureParams
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.os.*
import android.util.Rational
import android.view.*
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import nestling.Mode

val ink=Color(0xff191818)
val panel=Color(0xff232221)
val ivory=Color(0xfff6ecdf)
val softer=Color(0xffcfc6bd)
val line=Color(0xff494541)
val sage=Color(0xffa8c985)
val light=Color(0xffc1dda2)
val bad=Color(0xffffb59a)
val rounded=RoundedCornerShape(11.dp)

class Home:ComponentActivity(){
    private var pip by mutableStateOf(false)
    private var inFront by mutableStateOf(false)
    private var previewSelected=true
    private var launchPending=false
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        launchPending=savedInstanceState==null && intent.action==Intent.ACTION_MAIN
        enableEdgeToEdge(SystemBarStyle.dark(0),SystemBarStyle.dark(0))
        State.options=Local(this).read()
        setContent {
            MaterialTheme(colors=darkColors(primary=light,secondary=sage,surface=panel,background=ink,onSurface=ivory,onBackground=ivory)){
                Surface(color=ink,modifier=Modifier.fillMaxSize()){
                    Interface(inFront,pip)
                }
            }
        }
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        launchPending=intent.action==Intent.ACTION_MAIN
    }
    override fun onResume(){
        super.onResume()
        if(launchPending && State.service==null && Local(this).pair()!=null)start()
        launchPending=false
    }
    override fun onStart(){
        super.onStart()
        inFront=true
        // A stopped Compose tree may skip the intermediate hidden composition.
        State.video(previewSelected)
    }
    override fun onStop(){
        inFront=false
        State.video(false)
        // State.video already detached the decoder. Texture destruction releases the
        // Surface, or onStart can reuse it if Android kept the same view alive.
        if(!isChangingConfigurations && !State.options.background)stopService(Intent(this,Monitor::class.java))
        super.onStop()
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode:Boolean,newConfig:Configuration){
        super.onPictureInPictureModeChanged(isInPictureInPictureMode,newConfig)
        pip=isInPictureInPictureMode
    }
    private fun start(){
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),42)
        startForegroundService(Intent(this,Monitor::class.java))
    }
    @Composable fun Interface(inFront:Boolean,pip:Boolean){
        val local=remember{Local(this)}
        val o=State.options
        var settings by remember{mutableStateOf(false)}
        var full by remember{mutableStateOf(false)}
        var dialog by remember{mutableStateOf("")}
        var host by remember{mutableStateOf(local.pair()?.first()?:"")}
        var paired by remember{mutableStateOf(local.pair()!=null)}
        val active=State.service!=null
        val landscape=LocalConfiguration.current.orientation==Configuration.ORIENTATION_LANDSCAPE
        var showControls by remember(landscape){mutableStateOf(false)}
        val expanded=pip || full || (active && !settings && landscape && !showControls)
        SideEffect {
            previewSelected=!settings || expanded
            State.video(this@Home.inFront && previewSelected)
        }
        val change:(Options)->Unit={State.change(this,it)}
        val action:(String)->Unit={a->
            when(a){
                "Start"->if(paired)start() else dialog="Pair camera"
                "Stop"->stopService(Intent(this,Monitor::class.java))
                "Settings"->settings=true
                "Camera mode"->dialog=if(State.alwaysOn==true)"Use on-demand capture?" else "Keep camera always on?"
                "Back"->settings=false
                "Expand"->full=true
                "Shrink"->{full=false;settings=false;showControls=true}
                "PiP"->if(packageManager.hasSystemFeature("android.software.picture_in_picture")){
                    runCatching{enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16,9)).build())}
                        .onFailure{dialog="Picture-in-picture unavailable"}
                }else dialog="Picture-in-picture unavailable"
                else->dialog=a
            }
        }
        LaunchedEffect(active,o.awake){
            if(active && o.awake)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        LaunchedEffect(inFront){
            while(inFront){State.warning=warnings(this@Home);delay(2000)}
        }
        BackHandler(settings||expanded){if(settings)settings=false else action("Shrink")}
        val scroll=rememberScrollState()
        Box(if(pip)Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()){
            // Keep the same AndroidView in the same composition slot across size changes.
            val layout=if(expanded)Modifier.fillMaxSize()
                else Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal=17.dp)
            Column(layout){
                if(!expanded)Spacer(Modifier.height(12.dp))
                if(settings && !expanded)Settings(o,change,action,host)
                else Dashboard(o,change,action,inFront,paired,expanded,pip)
                if(!expanded)Spacer(Modifier.height(16.dp))
            }
        }
        if(dialog.isNotEmpty()&&!pip){
            var value by remember(dialog){mutableStateOf(if(dialog=="Name")o.name else host)}
            var code by remember(dialog){mutableStateOf("")}
            var trouble by remember(dialog){mutableStateOf("")}
            val pairing=dialog=="Pair camera"
            val rename=dialog=="Name"
            AlertDialog(onDismissRequest={dialog=""},shape=rounded,title={Text(dialog)},text={
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when(dialog){
                        "Pair camera","Name"->{
                            if(pairing)Text("Use the router address and this phone’s code from your PC. The app checks the saved server certificate first.")
                            OutlinedTextField(value,{value=it.take(32)},singleLine=true,label={Text(if(pairing)"Home Wi-Fi address" else "Name")})
                            if(pairing && paired)Text("Leave the code blank to reuse this phone’s saved code after an address change.")
                            if(pairing)OutlinedTextField(code,{code=it.filter(Char::isDigit).take(16)},singleLine=true,
                                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),
                                visualTransformation=PasswordVisualTransformation(),label={Text("16-digit phone code")})
                            Text(trouble,color=bad)
                        }
                        "Video quality"->Text("The router captures 1080p at 30 fps. Both phones share this setting. The 720p at 15 fps fallback uses less data. Changing the profile requires restarting the stream for both phones.")
                        "Use on-demand capture?"->Text("For both phones, stop the camera and microphones 30 seconds after the last viewer disconnects. Background listening keeps them active.")
                        "Keep camera always on?"->Text("The camera and microphones will stay active even when both phones stop monitoring. This affects both phones until you change it or the router service restarts.")
                        "Connection"->{
                            Text(if(paired)"Home Wi-Fi · $host\nPinned camera certificate\n${State.status}" else "No camera paired")
                            if(active){
                                Gap(10)
                                Label(State.diagnostics,14,color=softer)
                                if(State.detail.isNotBlank())Label(State.detail,14,color=bad)
                                if(State.warning.isNotBlank())Label(State.warning,14,color=bad)
                            }
                            if(active)Text("Stop monitoring before changing pairing.")
                            else {
                                TextButton(onClick={dialog="Pair camera"}){Text(if(paired)"Change pairing" else "Pair camera")}
                                if(paired)TextButton(onClick={local.forget();host="";paired=false;dialog=""}){Text("Forget on this phone")}
                            }
                        }
                        else->Text("This phone could not open a floating window.")
                    }
                }
            },confirmButton={TextButton(onClick={
                when{
                    dialog=="Use on-demand capture?" || dialog=="Keep camera always on?"->{
                        State.service?.requestMode(dialog=="Keep camera always on?")
                        dialog=""
                    }
                    pairing->{
                        val address=if('.' in value)value.trim() else "192.168.1."+value.trim()
                        val secret=code.ifBlank{local.pair()?.last().orEmpty()}
                        if(!validHost(address)||!secret.matches(Regex("[0-9]{16}")))trouble="Check the home address and all 16 digits."
                        else runCatching{local.save(address,secret)}.onSuccess{host=address;paired=true;dialog="";settings=false;start()}
                            .onFailure{trouble="Secure storage unavailable"}
                    }
                    rename->{if(value.isNotBlank()){change(o.copy(name=value.trim()));dialog=""}else trouble="Enter a name"}
                    else->dialog=""
                }
            }){Text(if(pairing)"Connect" else if(rename)"Save" else if(dialog.endsWith("?"))"Apply" else "Done")}},
            dismissButton={if(pairing||rename||dialog.endsWith("?"))TextButton(onClick={dialog=""}){Text("Cancel")}})
        }
    }
}

@Composable fun Feed(mod:Modifier,inFront:Boolean,full:Boolean,pip:Boolean,act:(String)->Unit){
    var scale by remember(full){mutableFloatStateOf(1f)}
    var offset by remember(full){mutableStateOf(Offset.Zero)}
    val active=State.service!=null
    val show=State.image
    val view=remember{arrayOfNulls<Surface>(1)}
    DisposableEffect(Unit){onDispose{
        if(view[0]!=null && State.screen===view[0])State.attach(null)
        view[0]?.release()
        view[0]=null
    }}
    BoxWithConstraints(mod.clip(if(full)RoundedCornerShape(0.dp) else rounded).background(Color.Black)
        .pointerInput(full){detectTapGestures(onTap={act(if(full)"Shrink" else "Expand")},onDoubleTap={scale=1f;offset=Offset.Zero})}
        .pointerInput(full){detectTransformGestures{_,pan,z,_->
            scale=(scale*z).coerceIn(1f,4f)
            val x=size.width*(scale-1)/2
            val y=size.height*(scale-1)/2
            offset=Offset((offset.x+pan.x).coerceIn(-x,x),(offset.y+pan.y).coerceIn(-y,y))
        }},contentAlignment=Alignment.Center){
        val w=minOf(maxWidth,maxHeight*16/9)
        if(inFront && active) AndroidView(factory={ctx->
            TextureView(ctx).apply{
                surfaceTextureListener=object:TextureView.SurfaceTextureListener{
                    override fun onSurfaceTextureAvailable(t:SurfaceTexture,w:Int,h:Int){
                        val s=Surface(t);view[0]=s;State.attach(s)
                    }
                    override fun onSurfaceTextureSizeChanged(t:SurfaceTexture,w:Int,h:Int){}
                    override fun onSurfaceTextureUpdated(t:SurfaceTexture){}
                    override fun onSurfaceTextureDestroyed(t:SurfaceTexture):Boolean{
                        if(State.screen===view[0])State.attach(null)
                        view[0]?.release();view[0]=null
                        return true
                    }
                }
            }
        },modifier=Modifier.width(w).aspectRatio(16f/9f).graphicsLayer {
            scaleX=scale;scaleY=scale;translationX=offset.x;translationY=offset.y
        })
        if(!show)Box(Modifier.fillMaxSize().background(Color(0xff121211)),contentAlignment=Alignment.Center){
            if(active)Text(State.status,color=ivory) else Button(onClick={act("Start")},shape=rounded){Text("Start monitoring")}
        }
        if(Capture.status.isNotEmpty())RecordingBadge(Capture.status,Capture.started,Modifier.align(Alignment.TopCenter))
        if(!pip){
            Row(Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha=.62f),rounded)){
                if(active && (show || Capture.status.isNotEmpty()))CaptureButtons()
                IconButton({act(if(full)"Shrink" else "Expand")},Modifier.size(62.dp)){
                    Glyph(if(full)Mark.Shrink else Mark.Expand,"Toggle full screen",39)
                }
            }
            if(full && active) IconButton({act("PiP")},Modifier.align(Alignment.BottomStart)){Glyph(Mark.FloatWindow,"Picture in picture")}
            if(scale>1f)TextButton({scale=1f;offset=Offset.Zero},Modifier.align(Alignment.TopEnd)){Text("Reset")}
        }
        if(full && State.status!="Live" && active)Text(State.status,Modifier.align(Alignment.TopStart).background(ink).padding(5.dp),color=bad)
    }
}

@Composable internal fun RecordingBadge(status:String,tap:Long,modifier:Modifier=Modifier){
    var seconds by remember(tap){mutableLongStateOf(0)}
    LaunchedEffect(tap,status){
        while(status=="REC"){
            val elapsed=(now()-tap).coerceAtLeast(0)
            seconds=elapsed/1000
            delay(1000-elapsed%1000)
        }
    }
    val label=if(status=="REC")"REC %02d:%02d".format(java.util.Locale.US,seconds/60,seconds%60) else status
    Text(label,modifier.padding(6.dp).background(if(status=="REC")Color(0xffac2525) else ink,rounded)
        .padding(horizontal=10.dp,vertical=4.dp),color=Color.White,fontWeight=FontWeight.Bold,fontSize=14.sp)
}

@Composable internal fun CaptureButtons(){
    val context=LocalContext.current
    var video by remember{mutableStateOf(false)}
    val permission=android.Manifest.permission.WRITE_EXTERNAL_STORAGE
    val request=rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){
        if(it)State.service?.capture(video)
        else android.widget.Toast.makeText(context,"Storage permission needed to save to Nestling",android.widget.Toast.LENGTH_SHORT).show()
    }
    fun take(clip:Boolean){
        if(Build.VERSION.SDK_INT>=29 || context.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED)
            State.service?.capture(clip)
        else {video=clip;request.launch(permission)}
    }
    val busy=Capture.status.isNotEmpty()
    IconButton({take(false)},Modifier.size(62.dp),enabled=State.image && !Capture.snapping){Glyph(Mark.Photo,"Save photo",34)}
    RecordControl(busy,Capture.status=="Saving…",{take(true)},{Capture.stop()})
}

@Composable internal fun RecordControl(busy:Boolean,saving:Boolean,record:()->Unit,stop:()->Unit){
    if(busy){
        IconButton(onClick=stop,enabled=!saving,modifier=Modifier.size(62.dp)
            .semantics{contentDescription=if(saving)"Saving recording" else "Stop recording"}){
            if(saving)CircularProgressIndicator(Modifier.size(30.dp),color=ivory)
            else Box(Modifier.size(36.dp).background(Color(0xffbc2525),RoundedCornerShape(6.dp)),
                contentAlignment=Alignment.Center){
                Box(Modifier.size(21.dp).background(Color.White))
            }
        }
    }else IconButton(record,Modifier.size(62.dp)){
        Box(Modifier.size(34.dp).border(2.dp,ivory,RoundedCornerShape(50))
            .semantics{contentDescription="Record video with camera audio"},
            contentAlignment=Alignment.Center){
            Box(Modifier.size(21.dp).background(Color(0xffff6259),RoundedCornerShape(50)))
        }
    }
}
