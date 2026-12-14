package local.nestling

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

enum class Mark(val path:String){
    Photo("M2 7 H7 L9 4 H15 L17 7 H22 V20 H2 Z M16 13 A4 4 0 1 1 8 13 A4 4 0 1 1 16 13"),
    Expand("M4 9 V4 H9 M15 4 H20 V9 M20 15 V20 H15 M9 20 H4 V15"),
    Shrink("M9 4 V9 H4 M20 9 H15 V4 M15 20 V15 H20 M4 15 H9 V20"),
    FloatWindow("M2 4 H22 V20 H2 Z M11 11 H19 V17 H11 Z"),
    Speaker("M2 9 H6 L11 5 V19 L6 15 H2 Z M15 8 Q19 12 15 16 M18 5 Q25 12 18 19"),
    Muted("M3 4 L21 21 M5 9 H3 V15 H7 L14 20 V17 M9 7 L14 3 V12"),
    Sound("M2 10 V14 M7 7 V17 M12 3 V21 M17 6 V18 M22 10 V14"),
    Phones("M4 13 V10 A8 8 0 0 1 20 10 V13 M4 12 H7 V20 H4 Q2 20 2 18 V14 Q2 12 4 12 M20 12 H17 V20 H20 Q22 20 22 18 V14 Q22 12 20 12"),
    Moon("M12 2 A10 10 0 1 0 22 15 A10 10 0 0 1 12 2 Z"),
    Video("M4 5 H14 Q17 5 17 8 V16 Q17 19 14 19 H4 Q1 19 1 16 V8 Q1 5 4 5 Z M17 10 L23 6 V18 L17 14"),
    Quality("M4 3 H20 Q24 3 24 7 V17 Q24 21 20 21 H4 Q0 21 0 17 V7 Q0 3 4 3 M5 9 V15 M5 12 H10 M10 9 V15 M14 9 H16 Q19 9 19 12 Q19 15 16 15 H14 Z"),
    Wifi("M2 9 Q12 0 22 9 M6 13 Q12 7 18 13 M10 17 Q12 15 14 17 L12 19 Z"),
    Broken("M4 4 L20 20 M11 6 L14 3 A4.6 4.6 0 0 1 21 10 L18 13 M6 11 L3 14 A4.6 4.6 0 0 0 10 21 L13 18 M15 9 L9 15"),
    Bell("M4 17 H20 L18 14 V10 A6 6 0 1 0 6 10 V14 Z M10 20 Q12 23 14 20 M12 4 V2"),
    Arrow("M4 12 H21 M11 5 L4 12 L11 19"),
    Next("M9 6 L15 12 L9 18"),
    Gear("M10 2 H14 L15 5 L17 6 L20 5 L22 9 L20 11 V13 L22 15 L20 19 L17 18 L15 19 L14 22 H10 L9 19 L7 18 L4 19 L2 15 L4 13 V11 L2 9 L4 5 L7 6 L9 5 Z M16 12 A4 4 0 1 1 8 12 A4 4 0 1 1 16 12")
}

@Composable fun Glyph(v:Mark,label:String?=null,size:Int=24,color:Color=ivory){
    val p=remember(v){PathParser().parsePathString(v.path).toPath()}
    Canvas(Modifier.size(size.dp).semantics{if(label!=null)contentDescription=label}){
        scale(this.size.width/24f,pivot=androidx.compose.ui.geometry.Offset.Zero){
            drawPath(p,color,style=Stroke(if(v==Mark.Gear)1.65f else 1.5f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}
