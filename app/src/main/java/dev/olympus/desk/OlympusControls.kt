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

internal data class DeskPalette(
 val background: Color, val surface: Color, val raised: Color,
 val text: Color, val muted: Color, val blue: Color,
 val green: Color,
 val selected: Color, val critical: Color, val track: Color, val onPrimary: Color, val onSelected: Color
)

internal val DarkDesk = DeskPalette(
 // Iris tokens: graphite ground, iris violet for brand, selection and primary actions only.
 Color(0xFF0B0D10), Color(0xFF14181D), Color(0xFF1B2027),
 Color(0xFFECEEF1), Color(0xFF9BA3AE), Color(0xFF9D8CFF),
 Color(0xFF3DD68C),
 Color(0xFF1F252D), Color(0xFFFF6B5E), Color(0xFF232931), Color(0xFF16112E), Color(0xFFECEEF1)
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
 ) { Text(label, color = ink, fontSize = 16.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
@Composable internal fun DeskSegments(items:List<String>,selected:String,choose:(String)->Unit,refresh:(()->Unit)?=null){
 Row(Modifier.fillMaxWidth().height(44.dp).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
  Row(Modifier.clip(RoundedCornerShape(12.dp)).background(DeskColors.surface).padding(3.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)){
   items.forEach{label->Box(Modifier.height(38.dp).clip(RoundedCornerShape(9.dp)).background(if(label==selected)Glance.irisSurface else Color.Transparent).selectable(selected=label==selected,role=Role.Tab,onClick={choose(label)}).padding(horizontal=12.dp),contentAlignment=Alignment.Center){Text(label,color=if(label==selected)Glance.irisText else DeskColors.muted,fontSize=14.sp,fontWeight=FontWeight.Medium,maxLines=1)}}
  }
  if(refresh!=null)IconButton(onClick=refresh,modifier=Modifier.size(40.dp)){Text("↻",color=DeskColors.blue,fontSize=22.sp)}
 }
}
