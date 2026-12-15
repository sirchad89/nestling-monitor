package local.nestling

import android.content.*
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.content.edit
import android.os.*
import android.provider.MediaStore
import android.view.PixelCopy
import android.widget.Toast
import androidx.compose.runtime.*
import java.io.*
import java.time.*
import java.util.concurrent.*
import kotlin.concurrent.thread

@Suppress("DEPRECATION")
private fun album(ctx:Context,video:Boolean,taken:Long,write:(FileOutputStream)->Unit){
    val day=Instant.ofEpochMilli(taken).atZone(ZoneId.systemDefault()).toLocalDate()
    val mime=if(video)"video/mp4" else "image/jpeg"
    val resolver=ctx.contentResolver
    val table=if(video)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val dir=File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),"Nestling")
    val names=DailyNames(day,video)
    val prefs=ctx.getSharedPreferences("capture_counts",Context.MODE_PRIVATE)
    val last=if(prefs.getString(names.extension,null)==day.toString())
        prefs.getInt(names.extension+"_count",0) else 0
    val existing=if(Build.VERSION.SDK_INT>=29){
        val display=MediaStore.MediaColumns.DISPLAY_NAME
        val path=MediaStore.MediaColumns.RELATIVE_PATH
        runCatching{
            resolver.query(table,arrayOf(display),"$path IN (?, ?) AND $display LIKE ?",
                arrayOf("DCIM/Nestling/","DCIM/Nestling",names.prefix+"%"),null)?.use{cursor->
                buildSet{while(cursor.moveToNext())add(cursor.getString(0))}
            }
        }.getOrNull().orEmpty()
    }else{
        check(dir.mkdirs() || dir.isDirectory)
        dir.list().orEmpty().toSet()
    }
    val (number,name)=names.next(last,existing)
    val values=ContentValues().apply{
        put(MediaStore.MediaColumns.DISPLAY_NAME,name)
        put(MediaStore.MediaColumns.MIME_TYPE,mime)
        put(MediaStore.Images.ImageColumns.DATE_TAKEN,taken)
        put(MediaStore.MediaColumns.TITLE,name.substringBeforeLast('.'))
        if(Build.VERSION.SDK_INT>=29){
            put(MediaStore.MediaColumns.RELATIVE_PATH,"DCIM/Nestling")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }else{
            val candidate=File(dir,name)
            check(!candidate.exists())
            put(MediaStore.MediaColumns.DATA,candidate.absolutePath)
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
        }
    }catch(e:Throwable){
        resolver.delete(uri,null,null)
        throw e
    }
    // Only completed saves advance the counter. Photos and videos have independent keys.
    prefs.edit {
        putString(names.extension,day.toString())
        putInt(names.extension+"_count",number)
    }
    // A gallery refresh is best effort. Never delete a saved file if indexing fails.
    runCatching{
        val column=MediaStore.MediaColumns.DATA
        val path=resolver.query(uri,arrayOf(column),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0) else null
        }
        if(!path.isNullOrEmpty())android.media.MediaScannerConnection.scanFile(ctx,
            arrayOf(path),arrayOf(mime)){_,_->resolver.notifyChange(table,null)}
        resolver.notifyChange(uri,null)
    }
}

internal class DailyNames(day:LocalDate,video:Boolean){
    private val month="Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split(' ')[day.monthValue-1]
    val prefix="Nursery $month ${day.dayOfMonth}, "
    val extension=if(video)"mp4" else "jpg"
    fun next(last:Int,existing:Set<String>):Pair<Int,String>{
        var number=last
        while(true){
            number++
            val name=prefix+number.toString().padStart(3,'0')+"."+extension
            if(name !in existing)return number to name
        }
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
    private class Session(val owner:Camera,val prefix:ArrayDeque<Packet>){
        val packets=ArrayBlockingQueue<Packet>(384)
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
        val taken=System.currentTimeMillis()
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
                        val ok=runCatching{album(ctx,false,taken){check(image.compress(Bitmap.CompressFormat.JPEG,95,it))}}.isSuccess
                        image.recycle()
                        main.post{done(ok)}
                    }
                },main)
            }.onFailure{done(false)}
            return
        }
        if(current!=null)return
        val tap=now()
        // Attach the live queue in the same critical section as the snapshot.
        val session=synchronized(owner.history){
            val recent=owner.history.snapshot()
            if(recent.isEmpty())null else Session(owner,recent).also{current=it}
        }
        if(session==null){
            message(ctx,"Video not ready. Try Record again in a moment.")
            return
        }
        started=tap
        status="REC"
        message(ctx,"Includes recent video and camera sound, even when muted")
        thread(name="nestling-clip"){
            val result=runCatching{
                val prefix=session.prefix
                val initial=prefix.removeFirst()
                album(ctx,true,taken){out->
                    Movie(out,w,h,splitKey(initial.data)).use{movie->
                        SoundEncoder(movie).use{sound->
                            sound.start()
                            movie.video(initial,0)
                            while(prefix.isNotEmpty() || !session.stopping || session.packets.isNotEmpty()){
                                val p=if(prefix.isNotEmpty())prefix.removeFirst() else session.packets.poll(100,TimeUnit.MILLISECONDS)?:continue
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
        val packet=Packet(kind,time,data)
        synchronized(owner.history){
            if(!owner.running || owner.screen==null)return
            owner.history.add(packet)
            val s=current?:return
            if(s.owner!==owner || s.stopping)return
            if(s.packets.offer(packet))return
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
