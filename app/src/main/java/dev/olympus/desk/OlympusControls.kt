package dev.olympus.desk

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

internal data class DeskPalette(
 val background: Color, val surface: Color, val raised: Color,
 val text: Color, val muted: Color, val blue: Color,
 val cobalt: Color, val lilac: Color, val apricot: Color, val green: Color,
 val attentionSurface: Color, val onAttention: Color, val selected: Color, val critical: Color, val track: Color, val onPrimary: Color, val onSelected: Color
)

internal val DarkDesk = DeskPalette(
 // Iris tokens: graphite ground, iris violet for brand, selection and primary actions only.
 Color(0xFF0B0D10), Color(0xFF14181D), Color(0xFF1B2027),
 Color(0xFFECEEF1), Color(0xFF9BA3AE), Color(0xFF9D8CFF),
 Color(0xFF7B6CF0), Color(0xFFC9BFFF), Color(0xFFF5A524), Color(0xFF3DD68C),
 Color(0xFF2A2010), Color(0xFFF5C26B), Color(0xFF1F252D), Color(0xFFFF6B5E), Color(0xFF232931), Color(0xFF16112E), Color(0xFFECEEF1)
)

internal val LocalDeskPalette = staticCompositionLocalOf { DarkDesk }
internal val DeskColors: DeskPalette @Composable get() = LocalDeskPalette.current
@Composable internal fun DeskAction(
 label: String, primary: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier,
 destructive: Boolean = false, description: String? = null, click: () -> Unit
) {
 val ink = if (!enabled) DeskColors.muted.copy(alpha = .5f) else if (destructive) Color(0xFF2A0C09) else if (primary) DeskColors.onPrimary else DeskColors.onSelected
 Box(
  modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
   .background(if (destructive) DeskColors.critical else if (primary) DeskColors.blue else DeskColors.selected)
   .clickable(enabled = enabled, role = Role.Button, onClick = click)
   .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier).padding(horizontal = 14.dp),
  contentAlignment = Alignment.Center
 ) { Text(label, color = ink, fontSize = 14.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
@Composable internal fun DeskSegments(items:List<String>,selected:String,choose:(String)->Unit,refresh:(()->Unit)?=null){
 Row(Modifier.fillMaxWidth().height(44.dp).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
  Row(Modifier.clip(RoundedCornerShape(12.dp)).background(DeskColors.surface).padding(3.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)){
   items.forEach{label->Box(Modifier.height(38.dp).clip(RoundedCornerShape(9.dp)).background(if(label==selected)Glance.irisSurface else Color.Transparent).selectable(selected=label==selected,role=Role.Tab,onClick={choose(label)}).padding(horizontal=12.dp),contentAlignment=Alignment.Center){Text(label,color=if(label==selected)Glance.irisText else DeskColors.muted,fontSize=14.sp,fontWeight=FontWeight.Medium,maxLines=1)}}
  }
  if(refresh!=null)IconButton(onClick=refresh,modifier=Modifier.size(40.dp)){Text("↻",color=DeskColors.blue,fontSize=22.sp)}
 }
}
@Composable internal fun DeskDisclosure(title:String,initiallyExpanded:Boolean=false,content:@Composable ()->Unit){
 var expanded by remember(title){mutableStateOf(initiallyExpanded)}
 Column(Modifier.fillMaxWidth()){
  HorizontalDivider(color=DeskColors.muted.copy(alpha=.13f),modifier=Modifier.padding(top=8.dp))
  Row(Modifier.fillMaxWidth().heightIn(min=40.dp).clickable{expanded=!expanded},verticalAlignment=Alignment.CenterVertically){Text(title,color=DeskColors.text,fontSize=13.sp,modifier=Modifier.weight(1f));Text(if(expanded)"⌃"else"⌄",color=DeskColors.muted,fontSize=19.sp)}
  if(expanded)content()
 }
}
@Composable internal fun DeskSearch(value:String,change:(String)->Unit,label:String){
 Row(Modifier.fillMaxWidth().padding(vertical=4.dp).clip(RoundedCornerShape(12.dp)).background(DeskColors.surface).padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
  androidx.compose.foundation.text.BasicTextField(value=value,onValueChange=change,singleLine=true,textStyle=LocalTextStyle.current.copy(color=DeskColors.text,fontSize=14.sp),modifier=Modifier.weight(1f),decorationBox={inner->Box{if(value.isBlank())Text(label,color=DeskColors.muted,fontSize=14.sp);inner()}})
 }
}
@Composable internal fun DeskPopup(expanded:Boolean,dismiss:()->Unit,items:List<Pair<String,()->Unit>>){if(expanded)Popup(alignment=Alignment.TopEnd,onDismissRequest=dismiss,properties=PopupProperties(focusable=true)){
 Column(Modifier.width(228.dp).clip(RoundedCornerShape(16.dp)).background(DeskColors.raised).border(1.dp,DeskColors.muted.copy(alpha=.12f),RoundedCornerShape(16.dp)).padding(6.dp)){
  items.forEach{(label,action)->Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).clickable{dismiss();action()}.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){Text(label,color=DeskColors.text,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}}
 }
}}

@Composable internal fun StatusPill(label:String,color:Color=Color.Unspecified){
 val tint = if (color == Color.Unspecified) DeskColors.green else color
 Row(Modifier.clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha=.10f)).padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
  Box(Modifier.size(5.dp).background(tint,RoundedCornerShape(3.dp)))
  Text(label,color=tint,fontSize=11.sp,maxLines=1)
 }
}
@Composable internal fun DeskEmpty(title:String,detail:String=""){
 Column(Modifier.fillMaxWidth().padding(vertical=22.dp,horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
  Text(title,color=DeskColors.text,fontSize=15.sp,fontWeight=FontWeight.Medium)
  if(detail.isNotBlank())Text(detail,color=DeskColors.muted,fontSize=12.sp)
 }
}

@Composable internal fun DeskModal(title:String,dismiss:()->Unit,content:@Composable ColumnScope.()->Unit){
 androidx.compose.ui.window.Dialog(onDismissRequest=dismiss,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
  ImmersiveDialogWindow()
  Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(20.dp),contentAlignment=Alignment.Center){
   Column(Modifier.widthIn(max=420.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(DeskColors.surface).padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
    Text(title,color=DeskColors.text,fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
    content()
   }
  }
 }
}
