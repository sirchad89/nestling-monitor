package local.nestling

import android.content.*
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.os.*
import android.provider.MediaStore
import android.view.PixelCopy
import android.widget.Toast
import androidx.compose.runtime.*
import java.io.*
import java.util.concurrent.*
import kotlin.concurrent.thread

@Suppress("DEPRECATION")
private fun album(ctx:Context,video:Boolean,write:(FileOutputStream)->Unit){
    val name="Nestling-${System.currentTimeMillis()}"+if(video)".mp4" else ".jpg"
    val mime=if(video)"video/mp4" else "image/jpeg"
    val resolver=ctx.contentResolver
    val table=if(video)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val values=ContentValues().apply{
        put(MediaStore.MediaColumns.DISPLAY_NAME,name)
        put(MediaStore.MediaColumns.MIME_TYPE,mime)
        if(Build.VERSION.SDK_INT>=29){
            put(MediaStore.MediaColumns.RELATIVE_PATH,"DCIM/Nestling")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }else{
            val dir=File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),"Nestling")
            check(dir.mkdirs() || dir.isDirectory)
            put(MediaStore.MediaColumns.DATA,File(dir,name).absolutePath)
        }
    }
    val uri=checkNotNull(resolver.insert(table,values))
    try {
        val fd=checkNotNull(resolver.openFileDescriptor(uri,"rw"))
        ParcelFileDescriptor.AutoCloseOutputStream(fd).use(write)
        resolver.openFileDescriptor(uri,"r")!!.use{check(it.statSize>0)}
        if(Build.VERSION.SDK_INT>=29){
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING,0)
            check(resolver.update(uri,values,null,null)==1)
        }else android.media.MediaScannerConnection.scanFile(ctx,
            arrayOf(values.getAsString(MediaStore.MediaColumns.DATA)),arrayOf(mime),null)
    }catch(e:Throwable){
        resolver.delete(uri,null,null)
        throw e
    }
}

internal object Capture {
    private val main=Handler(Looper.getMainLooper())
    var snapping by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var started by mutableLongStateOf(0)
        private set
    private class Session(val owner:Camera){
        val packets=ArrayBlockingQueue<Packet>(96)
        @Volatile var overflow=false
        @Volatile var stopping=false
    }
    @Volatile private var current:Session?=null
    private fun message(ctx:Context,text:String)=Toast.makeText(ctx,text,Toast.LENGTH_SHORT).show()
    fun begin(ctx:Context,owner:Camera,video:Boolean){
        val surface=State.screen
        if(!State.image || surface==null || !surface.isValid || owner.screen!==surface || !owner.running){
            message(ctx,"Wait for live video")
            return
        }
        val hd=State.quality=="1080p"
        val w=if(hd)1920 else 1280
        val h=if(hd)1080 else 720
        if(!video){
            if(snapping)return
            snapping=true
            fun done(ok:Boolean){
                snapping=false
                message(ctx,if(ok)"Photo saved to Nestling" else "Photo couldn’t be saved")
            }
            runCatching{
                val image=createBitmap(w,h)
                PixelCopy.request(surface,image,{result->
                    if(result!=PixelCopy.SUCCESS || State.screen!==surface || !State.image || !owner.running){
                        image.recycle()
                        done(false)
                    }else thread(name="nestling-photo"){
                        val ok=runCatching{album(ctx,false){check(image.compress(Bitmap.CompressFormat.JPEG,95,it))}}.isSuccess
                        image.recycle()
                        main.post{done(ok)}
                    }
                },main)
            }.onFailure{done(false)}
            return
        }
        if(current!=null)return
        val session=Session(owner)
        status="Starting…"
        current=session
        message(ctx,"Recording includes camera audio, even when muted")
        thread(name="nestling-clip"){
            val result=runCatching{
                val deadline=now()+15000
                var key:Packet?=null
                while(!session.stopping && now()<deadline){
                    val p=session.packets.poll(100,TimeUnit.MILLISECONDS)?:continue
                    if(p.kind=='K'){key=p;break}
                }
                val initial=checkNotNull(key)
                val start=now()
                main.post{if(current===session && !session.stopping){started=start;status="REC"}}
                album(ctx,true){out->
                    Movie(out,w,h,splitKey(initial.data)).use{movie->
                        SoundEncoder(movie).use{sound->
                            sound.start()
                            movie.video(initial,0)
                            while(!session.stopping || session.packets.isNotEmpty()){
                                val p=session.packets.poll(100,TimeUnit.MILLISECONDS)?:continue
                                val t=p.time-initial.time
                                if(p.kind=='A')sound.submit(p.data,t) else movie.video(p,t)
                            }
                            sound.submit(null)
                            check(movie.frames>=2 && movie.sounds>0)
                        }
                    }
                }
            }
            main.post{
                current=null
                status=""
                started=0
                message(ctx,when{
                    result.isFailure->"No clip saved. Check live video and free space."
                    session.overflow->"Recording stopped early. Short clip saved to Nestling."
                    else->"Video saved to Nestling"
                })
            }
        }
    }
    // Never let an encoder or slow disk block the monitor reader.
    fun offer(owner:Camera,kind:Char,time:Long,data:ByteArray){
        val s=current?:return
        if(s.owner!==owner || s.stopping)return
        if(!s.packets.offer(Packet(kind,time,data))){
            s.overflow=true
            s.stopping=true
            main.post{if(current===s)status="Saving…"}
        }
    }
    fun stop(owner:Camera?=null){
        val s=current?:return
        if(owner!=null && owner!==s.owner)return
        s.stopping=true
        status="Saving…"
    }
}
