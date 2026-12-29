package nl.daglog.recorder

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.MessageDigest
import java.security.SecureRandom

object PinStore {
    private const val PREFS = "daglog_pin_prefs"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_HASH = "pin_hash"

    private fun hash(pin: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$salt:$pin:daglog".toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun hasPin(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.contains(KEY_HASH) && prefs.contains(KEY_SALT)
    }

    fun savePin(context: Context, pin: String) {
        val saltBytes = ByteArray(16)
        SecureRandom().nextBytes(saltBytes)
        val salt = Base64.encodeToString(saltBytes, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SALT, salt)
            .putString(KEY_HASH, hash(pin, salt))
            .apply()
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(KEY_SALT, null) ?: return false
        val expected = prefs.getString(KEY_HASH, null) ?: return false
        return hash(pin, salt) == expected
    }

    fun clearPin(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

enum class PinMode { UNLOCK, SETUP, CHANGE }

private data class KeypadEntry(val digit: String, val letters: String)

private val KeypadRows = listOf(
    listOf(KeypadEntry("1", ""), KeypadEntry("2", "ABC"), KeypadEntry("3", "DEF")),
    listOf(KeypadEntry("4", "GHI"), KeypadEntry("5", "JKL"), KeypadEntry("6", "MNO")),
    listOf(KeypadEntry("7", "PQRS"), KeypadEntry("8", "TUV"), KeypadEntry("9", "WXYZ"))
)

@Composable
fun PinLockScreen(
    mode: PinMode,
    isRecordingActive: Boolean,
    onVerify: (String) -> Boolean,
    onSaveNew: (String) -> Unit,
    onUnlocked: () -> Unit,
    onCancel: (() -> Unit)? = null
) {
    val bg = Color(0xFF060608)
    val orange = Color(0xFFFF6200)
    val muted = Color(0xFF91919A)
    val pinLen = 5

    var step by remember(mode) {
        mutableStateOf(
            when (mode) {
                PinMode.UNLOCK -> "unlock"
                PinMode.CHANGE -> "verifyOld"
                PinMode.SETUP -> "enterNew"
            }
        )
    }
    var digits by remember { mutableStateOf("") }
    var pendingNew by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun onDigitPressed(d: String) {
        if (digits.length >= pinLen) return
        errorMsg = null
        val next = digits + d
        digits = next
        if (next.length == pinLen) {
            when (step) {
                "unlock" -> {
                    if (onVerify(next)) {
                        digits = ""
                        onUnlocked()
                    } else {
                        errorMsg = "Onjuiste code. Probeer opnieuw."
                        digits = ""
                    }
                }
                "verifyOld" -> {
                    if (onVerify(next)) {
                        digits = ""
                        step = "enterNew"
                    } else {
                        errorMsg = "Huidige code klopt niet."
                        digits = ""
                    }
                }
                "enterNew" -> {
                    pendingNew = next
                    digits = ""
                    step = "confirmNew"
                }
                "confirmNew" -> {
                    if (next == pendingNew) {
                        onSaveNew(next)
                        digits = ""
                        onUnlocked()
                    } else {
                        errorMsg = "Codes komen niet overeen. Kies opnieuw."
                        pendingNew = ""
                        digits = ""
                        step = "enterNew"
                    }
                }
            }
        }
    }

    val title = when (step) {
        "unlock" -> "Voer je toegangscode in"
        "verifyOld" -> "Huidige code invoeren"
        "enterNew" -> "Kies een 5-cijferige code"
        else -> "Bevestig je nieuwe code"
    }

    val subtitle = when {
        step == "unlock" && isRecordingActive -> "Opname loopt op de achtergrond gewoon door."
        step == "unlock" -> "Daglog is vergrendeld."
        step == "confirmNew" -> "Voer dezelfde 5 cijfers nog een keer in."
        else -> "Deze code wordt versleuteld lokaal bewaard."
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 24.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(modifier = Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0B0B0E))
                    .border(1.dp, Color(0xFF27272A), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(40.dp)) {
                    val w = size.width
                    val h = size.height
                    val outer = Path().apply {
                        moveTo(w * 0.5f, h * 0.1f)
                        lineTo(w * 0.85f, h * 0.5f)
                        lineTo(w * 0.5f, h * 0.9f)
                        lineTo(w * 0.15f, h * 0.5f)
                        close()
                    }
                    val inner = Path().apply {
                        moveTo(w * 0.5f, h * 0.28f)
                        lineTo(w * 0.7f, h * 0.5f)
                        lineTo(w * 0.5f, h * 0.72f)
                        lineTo(w * 0.3f, h * 0.5f)
                        close()
                    }
                    drawPath(outer, color = orange)
                    drawPath(inner, color = Color(0xFF0B0B0E))
                    drawCircle(color = orange, radius = w * 0.08f, center = Offset(w * 0.5f, h * 0.5f))
                }
            }

            Spacer(modifier = Modifier.height(22.dp))
            Text(title, color = Color(0xFFF4F4F5), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            Text(subtitle, color = muted, fontSize = 12.sp)

            Spacer(modifier = Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                repeat(pinLen) { idx ->
                    val filled = idx < digits.length
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (filled) orange else Color.Transparent)
                            .border(
                                width = 2.dp,
                                color = if (errorMsg != null) Color(0xFFEF4444) else orange,
                                shape = CircleShape
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = errorMsg ?: "",
                color = Color(0xFFF87171),
                fontSize = 12.sp
            )
        }

        Column(
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KeypadRows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { item ->
                        Column(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { onDigitPressed(item.digit) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(item.digit, fontSize = 32.sp, color = orange)
                            Text(item.letters, fontSize = 10.sp, color = muted, letterSpacing = 1.5.sp)
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Box(modifier = Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    if (onCancel != null) {
                        TextButton(onClick = onCancel) {
                            Text("Annuleer", color = muted, fontSize = 12.sp)
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = orange.copy(alpha = 0.7f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onDigitPressed("0") },
                    contentAlignment = Alignment.Center
                ) {
                    Text("0", fontSize = 32.sp, color = orange)
                }

                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable {
                            errorMsg = null
                            if (digits.isNotEmpty()) digits = digits.dropLast(1)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                        contentDescription = "Verwijder cijfer",
                        tint = orange,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}
