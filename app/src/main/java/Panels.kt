package local.nestling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import nestling.Mode

@Composable fun Label(s:String,size:Int=16,weight:FontWeight=FontWeight.Normal,color:Color=ivory,mod:Modifier=Modifier){
    Text(s,mod,color=color,fontSize=size.sp,fontWeight=weight,lineHeight=(size+4).sp)
}
@Composable fun Rule()=Divider(color=line,thickness=.7.dp)
@Composable fun Gap(n:Int)=Spacer(Modifier.height(n.dp))
@Composable fun RowScope.Push()=Spacer(Modifier.weight(1f))
@Composable fun Bar(name:String,value:Float,change:(Float)->Unit){
    Slider(value,change,modifier=Modifier.fillMaxWidth().semantics{contentDescription=name},
        colors=SliderDefaults.colors(thumbColor=light,activeTrackColor=light,inactiveTrackColor=Color(0xff605b58)))
}
@Composable fun Choice(v:Mark,title:String,on:Boolean,set:(Boolean)->Unit){
    Rule()
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=on,role=Role.Switch,onValueChange=set),verticalAlignment=Alignment.CenterVertically){
        Glyph(v)
        Spacer(Modifier.width(18.dp))
        Label(title,mod=Modifier.weight(1f))
        Box(Modifier.size(44.dp,24.dp).background(if(on)sage else Color(0xff5b5756),CircleShape).padding(3.dp),
            contentAlignment=if(on)Alignment.CenterEnd else Alignment.CenterStart){
            Box(Modifier.size(18.dp).background(if(on)Color(0xfffff9ee) else softer,CircleShape))
        }
    }
}
@Composable fun Dashboard(o:Options,change:(Options)->Unit,act:(String)->Unit,visible:Boolean,paired:Boolean,
                          full:Boolean=false,pip:Boolean=false){
    if(!full)DashboardHeader(o,act)
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val size=if(full)Modifier.fillMaxSize() else Modifier.wrapContentWidth(Alignment.CenterHorizontally,unbounded=true)
            .requiredWidth(maxWidth+22.dp).aspectRatio(4f/3f)
        Feed(size,visible,full,pip,act)
    }
    if(!full)DashboardControls(o,change,act,paired)
}
@Composable private fun DashboardHeader(o:Options,act:(String)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=54.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(painterResource(R.drawable.nest),null,Modifier.size(52.dp,46.dp),tint=sage)
        Spacer(Modifier.width(9.dp))
        Text("Nestling",fontFamily=FontFamily.Serif,fontSize=31.sp,color=ivory,modifier=Modifier.weight(1f))
        IconButton({act("Settings")}){Glyph(Mark.Gear,"Settings",29)}
    }
    Gap(10)
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
        Label(o.name,29,FontWeight.SemiBold,mod=Modifier.weight(1f).clickable{act("Name")})
        val live=State.status=="Live"
        val dot=if(live)sage else if(State.service==null)softer else bad
        Row(Modifier.heightIn(min=48.dp).clickable(onClickLabel="Connection details"){act("Connection")},
            verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(10.dp).background(dot,CircleShape))
            Spacer(Modifier.width(8.dp))
            Label(State.status,17,mod=Modifier.widthIn(max=160.dp).semantics{liveRegion=LiveRegionMode.Polite})
        }
    }
    if(State.detail.isNotBlank())Label(State.detail,14,color=if(State.status=="Resuming video")softer else bad)
    if(State.detail.contains("Audio focus lost")){
        TextButton({State.service?.resumeListening()}){Text("Resume listening")}
    }
    Gap(9)
}
@Composable private fun DashboardControls(o:Options,change:(Options)->Unit,act:(String)->Unit,paired:Boolean){
    Gap(12)
    val meter=State.meter
    Row(verticalAlignment=Alignment.CenterVertically){
        Label("Sound level",17,FontWeight.Medium)
        Push()
        Label(when{meter==null->"Unavailable";meter<.34f->"Quiet";meter<.66f->"Moderate";else->"Loud"},16)
    }
    Gap(10)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){
        repeat(30){i->
            val color=if(meter!=null && i< meter*30)sage else Color(0xff484441)
            Box(Modifier.weight(1f).height(12.dp).background(color,RoundedCornerShape(2.dp)))
        }
    }
    Gap(20)
    Label("Listening mode",17,FontWeight.Medium)
    Gap(9)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)){
        Mode.entries.forEach {mode->
            val chosen=mode==o.mode
            val fg=if(chosen)ink else ivory
            val label=when(mode){Mode.ALWAYS->"Always";Mode.ON_SOUND->"On sound";Mode.MUTED->"Muted"}
            Column(Modifier.weight(1f).clip(rounded).background(if(chosen)sage else panel)
                .border(1.dp,if(chosen)sage else line,rounded).clickable(role=Role.RadioButton){change(o.copy(mode=mode))}
                .semantics{selected=chosen}.heightIn(min=76.dp).padding(vertical=9.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                Glyph(when(mode){Mode.ALWAYS->Mark.Speaker;Mode.ON_SOUND->Mark.Sound;Mode.MUTED->Mark.Muted},size=31,color=fg)
                Gap(5)
                Label(label,15,if(chosen)FontWeight.Medium else FontWeight.Normal,fg)
            }
        }
    }
    Gap(7)
    Row(verticalAlignment=Alignment.CenterVertically){
        Glyph(Mark.Speaker)
        Spacer(Modifier.width(8.dp))
        Bar("Listening volume",o.gain){change(o.copy(gain=it))}
    }
    Gap(4)
    Choice(Mark.Phones,"Background audio",o.background){change(o.copy(background=it))}
    Choice(Mark.Moon,"Keep screen awake",o.awake){change(o.copy(awake=it))}
    if(State.warning.isNotEmpty())Label(State.warning,14,color=bad)
    Gap(8)
    if(State.service!=null)OutlinedButton({act("Stop")},Modifier.fillMaxWidth().heightIn(min=48.dp),shape=rounded,
        border=BorderStroke(1.dp,line)){Text("Stop monitoring",color=ivory)}
    else TextButton({act("Pair camera")},Modifier.fillMaxWidth()){
        Text(if(paired)"Change pairing" else "Pair camera")
    }
}

@Composable fun CardGroup(title:String,body:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().clip(rounded).background(panel).border(.7.dp,line,rounded).padding(horizontal=15.dp)){
        Gap(10)
        Label(title,17,FontWeight.SemiBold,sage)
        Gap(10)
        body()
    }
    Gap(11)
}
@Composable fun Setting(icon:Mark,title:String,value:String?,arrow:Boolean=true,click:(()->Unit)?=null){
    Rule()
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).then(if(click!=null)Modifier.clickable(onClick=click) else Modifier),
        verticalAlignment=Alignment.CenterVertically){
        Glyph(icon)
        Spacer(Modifier.width(15.dp))
        Label(title,mod=Modifier.weight(1f))
        if(value!=null)Label(value,color=softer,mod=Modifier.widthIn(max=125.dp))
        if(arrow)Glyph(Mark.Next,size=21)
    }
}

@Composable fun Settings(o:Options,change:(Options)->Unit,act:(String)->Unit,host:String){
    Row(Modifier.heightIn(min=51.dp),verticalAlignment=Alignment.CenterVertically){
        IconButton({act("Back")}){Glyph(Mark.Arrow,"Back")}
        Label("Settings",24,FontWeight.SemiBold)
    }
    Gap(6)
    CardGroup("Camera"){
        Setting(Mark.Video,"Name",o.name){act("Name")}
        Setting(Mark.Quality,"Video quality",State.quality){act("Video quality")}
        State.alwaysOn?.let { enabled->
            Setting(Mark.Moon,"Camera mode",if(enabled)"Always on" else "On-demand"){act("Camera mode")}
        }
        Setting(Mark.Wifi,"Connection",if(host.isEmpty())"Pair" else "Home Wi-Fi",false){act("Connection")}
    }
    CardGroup("Sound activation"){
        Setting(Mark.Sound,"Sensitivity",when{ o.sensitivity<.34f->"Low";o.sensitivity<.67f->"Medium";else->"High"}){
            change(o.copy(sensitivity=when{ o.sensitivity<.34f->.5f;o.sensitivity<.67f->.85f;else->.15f}))
        }
        Bar("Sound sensitivity",o.sensitivity){change(o.copy(sensitivity=it))}
        Label("Higher sensitivity picks up quieter sounds.",13,color=softer)
        Gap(13)
    }
    CardGroup("Alerts"){
        Choice(Mark.Broken,"Connection lost",o.loss){change(o.copy(loss=it))}
        Choice(Mark.Video,"Video frozen",o.frozen){change(o.copy(frozen=it))}
        Setting(Mark.Speaker,"Alert volume",null,false)
        Box(Modifier.padding(start=33.dp)){Bar("Alert volume",o.alert){change(o.copy(alert=it))}}
        Gap(3)
        OutlinedButton({soundAlert(o.alert,test=true)},Modifier.fillMaxWidth().heightIn(min=48.dp),shape=rounded,
            colors=ButtonDefaults.outlinedButtonColors(backgroundColor=Color.Transparent),border=BorderStroke(1.4.dp,light)){
            Glyph(Mark.Bell,color=light)
            Spacer(Modifier.width(12.dp))
            Label("Test alert",17)
        }
        if(State.testMessage.isNotBlank() && State.testMessage!=AlertResult.FAILED.message){
            Label(State.testMessage,14,color=softer,mod=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        }
        Gap(15)
    }
    if(State.warning.isNotBlank())Label(State.warning,14,color=bad)
    Gap(12)
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){Label("Nestling 1.2.2",13,color=softer)}
}
