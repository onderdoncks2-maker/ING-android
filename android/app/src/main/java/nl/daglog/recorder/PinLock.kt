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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.delay
import java.security.MessageDigest
import java.security.SecureRandom

object PinStore {
    private const val PREFS = "daglog_pin_prefs_v2"
    private const val KEY_SALT_1 = "pin_salt_1"
    private const val KEY_HASH_1 = "pin_hash_1"
    private const val KEY_SALT_2 = "pin_salt_2"
    private const val KEY_HASH_2 = "pin_hash_2"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"

    const val CODE1_LENGTH = 6
    const val CODE2_LENGTH = 8

    private fun hash(pin: String, salt: String, slot: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$salt:$slot:$pin:daglog".toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun generateSalt(): String {
        val saltBytes = ByteArray(16)
        SecureRandom().nextBytes(saltBytes)
        return Base64.encodeToString(saltBytes, Base64.NO_WRAP)
    }

    fun hasPin(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.contains(KEY_HASH_1) && prefs.contains(KEY_SALT_1) &&
            prefs.contains(KEY_HASH_2) && prefs.contains(KEY_SALT_2)
    }

    fun savePins(context: Context, code1: String, code2: String) {
        val salt1 = generateSalt()
        val salt2 = generateSalt()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SALT_1, salt1)
            .putString(KEY_HASH_1, hash(code1, salt1, "1"))
            .putString(KEY_SALT_2, salt2)
            .putString(KEY_HASH_2, hash(code2, salt2, "2"))
            .apply()
    }

    fun verifyCode1(context: Context, code1: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(KEY_SALT_1, null) ?: return false
        val expected = prefs.getString(KEY_HASH_1, null) ?: return false
        return hash(code1, salt, "1") == expected
    }

    fun verifyCode2(context: Context, code2: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(KEY_SALT_2, null) ?: return false
        val expected = prefs.getString(KEY_HASH_2, null) ?: return false
        return hash(code2, salt, "2") == expected
    }

    fun isBiometricEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BIOMETRIC_ENABLED, true)
    }

    fun setBiometricEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BIOMETRIC_ENABLED, enabled)
            .apply()
    }

    fun clearPin(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("daglog_pin_prefs", Context.MODE_PRIVATE).edit().clear().apply()
    }
}

object BiometricHelper {
    private const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun canAuthenticate(context: Context): Boolean {
        return runCatching {
            val manager = BiometricManager.from(context)
            manager.canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }

    fun promptUnlock(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        runCatching {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        super.onAuthenticationError(errorCode, errString)
                        if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                            errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_CANCELED
                        ) {
                            onError(errString.toString())
                        }
                    }
                }
            )

            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Ontgrendel Daglog")
                .setSubtitle("Gebruik je vingerafdruk als alternatief voor beide pincodes")
                .setNegativeButtonText("Gebruik pincodes")
                .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
                .build()

            prompt.authenticate(info)
        }.onFailure { err ->
            onError(err.message ?: "Vingerafdruk niet beschikbaar.")
        }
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
    biometricAvailable: Boolean = false,
    onRequestBiometric: (() -> Unit)? = null,
    onVerifyCode1: (String) -> Boolean,
    onVerifyCode2: (String) -> Boolean,
    onSavePins: (String, String) -> Unit,
    onUnlocked: () -> Unit,
    onCancel: (() -> Unit)? = null
) {
    val bg = Color(0xFF000000)
    val accent = Color(0xFF0A84FF)
    val errorRed = Color(0xFFFF3B30)
    val muted = Color(0x99EBEBF5)
    val glassKey = Color(0x14FFFFFF)
    val glassKeyBorder = Color(0x21FFFFFF)

    var step by remember(mode) {
        mutableStateOf(
            when (mode) {
                PinMode.UNLOCK -> "unlock1"
                PinMode.CHANGE -> "verifyOld1"
                PinMode.SETUP -> "newCode1"
            }
        )
    }
    var digits by remember { mutableStateOf("") }
    var pendingCode1 by remember { mutableStateOf("") }
    var pendingCode2 by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var autoPrompted by remember(mode) { mutableStateOf(false) }

    val activeLength = if (step.endsWith("2")) PinStore.CODE2_LENGTH else PinStore.CODE1_LENGTH

    LaunchedEffect(mode, biometricAvailable) {
        if (mode == PinMode.UNLOCK && biometricAvailable && onRequestBiometric != null && !autoPrompted) {
            autoPrompted = true
            delay(180L)
            onRequestBiometric()
        }
    }

    fun onDigitPressed(d: String) {
        if (digits.length >= activeLength) return
        errorMsg = null
        val next = digits + d
        digits = next
        if (next.length == activeLength) {
            when (step) {
                "unlock1" -> {
                    if (onVerifyCode1(next)) {
                        digits = ""
                        step = "unlock2"
                    } else {
                        errorMsg = "Code 1 is onjuist. Probeer opnieuw."
                        digits = ""
                    }
                }
                "unlock2" -> {
                    if (onVerifyCode2(next)) {
                        digits = ""
                        onUnlocked()
                    } else {
                        errorMsg = "Code 2 is onjuist. Begin opnieuw bij code 1."
                        digits = ""
                        step = "unlock1"
                    }
                }
                "verifyOld1" -> {
                    if (onVerifyCode1(next)) {
                        digits = ""
                        step = "verifyOld2"
                    } else {
                        errorMsg = "Huidige code 1 klopt niet."
                        digits = ""
                    }
                }
                "verifyOld2" -> {
                    if (onVerifyCode2(next)) {
                        digits = ""
                        step = "newCode1"
                    } else {
                        errorMsg = "Huidige code 2 klopt niet. Begin opnieuw bij code 1."
                        digits = ""
                        step = "verifyOld1"
                    }
                }
                "newCode1" -> {
                    pendingCode1 = next
                    digits = ""
                    step = "confirmCode1"
                }
                "confirmCode1" -> {
                    if (next == pendingCode1) {
                        digits = ""
                        step = "newCode2"
                    } else {
                        errorMsg = "Code 1 komt niet overeen. Kies opnieuw."
                        pendingCode1 = ""
                        digits = ""
                        step = "newCode1"
                    }
                }
                "newCode2" -> {
                    pendingCode2 = next
                    digits = ""
                    step = "confirmCode2"
                }
                "confirmCode2" -> {
                    if (next == pendingCode2) {
                        onSavePins(pendingCode1, next)
                        digits = ""
                        onUnlocked()
                    } else {
                        errorMsg = "Code 2 komt niet overeen. Kies opnieuw."
                        pendingCode2 = ""
                        digits = ""
                        step = "newCode2"
                    }
                }
            }
        }
    }

    val stepBadge = if (step.endsWith("2")) "STAP 2 VAN 2 · 8 CIJFERS" else "STAP 1 VAN 2 · 6 CIJFERS"

    val title = when (step) {
        "unlock1" -> "Voer code 1 in (6 cijfers)"
        "unlock2" -> "Voer code 2 in (8 cijfers)"
        "verifyOld1" -> "Huidige code 1 invoeren"
        "verifyOld2" -> "Huidige code 2 invoeren"
        "newCode1" -> "Kies code 1 (6 cijfers)"
        "confirmCode1" -> "Bevestig code 1 (6 cijfers)"
        "newCode2" -> "Kies code 2 (8 cijfers)"
        else -> "Bevestig code 2 (8 cijfers)"
    }

    val subtitle = when {
        (step == "unlock1" || step == "unlock2") && isRecordingActive ->
            "Opname loopt op de achtergrond gewoon door."
        step == "unlock1" || step == "unlock2" ->
            "Beide codes zijn nodig om Daglog te openen."
        step == "confirmCode1" || step == "confirmCode2" ->
            "Voer dezelfde $activeLength cijfers nog een keer in."
        else ->
            "Beide codes worden versleuteld lokaal bewaard."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x2E0A84FF), Color.Transparent),
                        center = Offset(500f, 360f),
                        radius = 760f
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(modifier = Modifier.height(20.dp))
                Image(
                    painter = painterResource(id = R.drawable.ic_daglog_logo),
                    contentDescription = "Daglog logo",
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .border(1.dp, glassKeyBorder, RoundedCornerShape(20.dp))
                )

                Spacer(modifier = Modifier.height(18.dp))
                Text(stepBadge, color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(title, color = Color(0xFFF5F5F7), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                Text(subtitle, color = muted, fontSize = 12.sp)

                Spacer(modifier = Modifier.height(26.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(if (activeLength > 6) 10.dp else 14.dp)) {
                    repeat(activeLength) { idx ->
                        val filled = idx < digits.length
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(if (filled) accent else Color.Transparent)
                                .border(
                                    width = 2.dp,
                                    color = if (errorMsg != null) errorRed else accent,
                                    shape = CircleShape
                                )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = errorMsg ?: "",
                    color = errorRed,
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
                                    .clip(CircleShape)
                                    .background(glassKey)
                                    .border(1.dp, glassKeyBorder, CircleShape)
                                    .clickable { onDigitPressed(item.digit) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(item.digit, fontSize = 32.sp, color = Color(0xFFF5F5F7), fontWeight = FontWeight.Medium)
                                Text(item.letters, fontSize = 10.sp, color = muted, letterSpacing = 1.5.sp)
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Box(modifier = Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                        when {
                            onCancel != null -> {
                                TextButton(onClick = onCancel) {
                                    Text("Annuleer", color = muted, fontSize = 12.sp)
                                }
                            }
                            mode == PinMode.UNLOCK && biometricAvailable && onRequestBiometric != null -> {
                                Box(
                                    modifier = Modifier
                                        .size(62.dp)
                                        .clip(CircleShape)
                                        .background(accent.copy(alpha = 0.18f))
                                        .border(1.dp, accent.copy(alpha = 0.4f), CircleShape)
                                        .clickable { onRequestBiometric() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Fingerprint,
                                        contentDescription = "Ontgrendel met vingerafdruk",
                                        tint = accent,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = accent.copy(alpha = 0.75f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .background(glassKey)
                            .border(1.dp, glassKeyBorder, CircleShape)
                            .clickable { onDigitPressed("0") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("0", fontSize = 32.sp, color = Color(0xFFF5F5F7), fontWeight = FontWeight.Medium)
                    }

                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .clickable {
                                errorMsg = null
                                if (digits.isNotEmpty()) digits = digits.dropLast(1)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = "Verwijder cijfer",
                            tint = accent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}
