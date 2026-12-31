package nl.daglog.recorder

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun DecoyScreen(
    onLock: () -> Unit
) {
    var decoyTab by remember { mutableIntStateOf(0) }
    var dummyRecording by remember { mutableStateOf(false) }
    var dummySeconds by remember { mutableIntStateOf(0) }

    LaunchedEffect(dummyRecording) {
        if (dummyRecording) {
            while (true) {
                delay(1000L)
                dummySeconds += 1
            }
        } else {
            dummySeconds = 0
        }
    }

    val timerText = String.format(
        java.util.Locale.US,
        "%02d:%02d:%02d",
        dummySeconds / 3600,
        (dummySeconds % 3600) / 60,
        dummySeconds % 60
    )

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Surface(
                color = Color(0xD81C1C1E),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                border = BorderStroke(1.dp, GlassBorder)
            ) {
                NavigationBar(containerColor = Color.Transparent) {
                    NavigationBarItem(
                        selected = decoyTab == 0,
                        onClick = { decoyTab = 0 },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            indicatorColor = AccentBlue.copy(alpha = 0.22f),
                            unselectedIconColor = MutedZinc,
                            unselectedTextColor = MutedZinc
                        ),
                        icon = { Icon(Icons.Default.Mic, contentDescription = "Opnemen") },
                        label = { Text("Opnemen", fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                    )
                    NavigationBarItem(
                        selected = decoyTab == 1,
                        onClick = { decoyTab = 1 },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            indicatorColor = AccentBlue.copy(alpha = 0.22f),
                            unselectedIconColor = MutedZinc,
                            unselectedTextColor = MutedZinc
                        ),
                        icon = { Icon(Icons.Default.FormatListBulleted, contentDescription = "Tijdlijn") },
                        label = { Text("Tijdlijn", fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                    )
                    NavigationBarItem(
                        selected = decoyTab == 2,
                        onClick = { decoyTab = 2 },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentBlue,
                            selectedTextColor = AccentBlue,
                            indicatorColor = AccentBlue.copy(alpha = 0.22f),
                            unselectedIconColor = MutedZinc,
                            unselectedTextColor = MutedZinc
                        ),
                        icon = { Icon(Icons.Default.People, contentDescription = "Sprekers") },
                        label = { Text("Sprekers", fontSize = 11.sp, fontWeight = FontWeight.Medium) }
                    )
                }
            }
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_daglog_logo),
                        contentDescription = "Mike Drop logo",
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Mike Drop", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkLight)
                }
                IconButton(onClick = onLock) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Vergrendel app",
                        tint = MutedZinc
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            when (decoyTab) {
                0 -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (dummyRecording) Color(0x3330D158) else Color(0x1A8E8E93),
                            border = BorderStroke(1.dp, if (dummyRecording) Color(0x6630D158) else GlassBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (dummyRecording) Color(0xFF30D158) else MutedZinc)
                                )
                                Text(
                                    text = if (dummyRecording) "Opname gestart (stand-by)" else "Gereed om op te nemen",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (dummyRecording) Color(0xFF30D158) else MutedZinc
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Text(
                            text = timerText,
                            fontSize = 54.sp,
                            fontWeight = FontWeight.Light,
                            color = InkLight,
                            fontFamily = FontFamily.Monospace
                        )

                        Spacer(modifier = Modifier.height(24.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.height(36.dp)
                        ) {
                            repeat(20) { i ->
                                val h = if (dummyRecording) (6 + ((i * 3 + dummySeconds * 5) % 18)).dp else 4.dp
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(h)
                                        .clip(CircleShape)
                                        .background(if (dummyRecording) AccentBlue else Color(0x338E8E93))
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(36.dp))

                        Box(
                            modifier = Modifier
                                .size(112.dp)
                                .clip(CircleShape)
                                .background(if (dummyRecording) Color(0xFFFF453A) else AccentBlue)
                                .clickable { dummyRecording = !dummyRecording },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = if (dummyRecording) Icons.Default.Stop else Icons.Default.Mic,
                                    contentDescription = if (dummyRecording) "Stop" else "Opnemen",
                                    tint = Color.White,
                                    modifier = Modifier.size(38.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = if (dummyRecording) "Stop" else "Opnemen",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(32.dp))

                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            border = GlassStroke,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Microfoon", fontSize = 12.sp, color = MutedZinc)
                                    Text("Ingebouwd (standaard)", fontSize = 12.sp, color = InkLight)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Locatie", fontSize = 12.sp, color = MutedZinc)
                                    Text("Achtergrond actief", fontSize = 12.sp, color = InkLight)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Opslag", fontSize = 12.sp, color = MutedZinc)
                                    Text("Lokaal op toestel", fontSize = 12.sp, color = InkLight)
                                }
                            }
                        }
                    }
                }
                1 -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.FormatListBulleted,
                            contentDescription = null,
                            tint = MutedZinc,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text("Geen opnames voor vandaag", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Start een opname om het gesprek automatisch uitgeschreven te zien.",
                            fontSize = 12.sp,
                            color = MutedZinc,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                2 -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.People,
                            contentDescription = null,
                            tint = MutedZinc,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text("Nog geen sprekers geregistreerd", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Tijdens opnames worden stemmen automatisch herkend en bewaard.",
                            fontSize = 12.sp,
                            color = MutedZinc,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
