package nl.daglog.recorder

import android.content.Context
import android.util.Base64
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
    private const val PREFS = "daglog_pin_prefs_v3"
    private const val PREFS_LEGACY = "daglog_pin_prefs_v2"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"

    // Legacy keys
    private const val KEY_SALT_1 = "pin_salt_1"
    private const val KEY_HASH_1 = "pin_hash_1"

    const val PIN_LENGTH = 6
    const val DECOY_PIN = "123456"

    // Backward compatibility constants
    const val CODE1_LENGTH = 6
    const val CODE2_LENGTH = 6

    private fun hash(pin: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$salt:$pin:daglog_v3".toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun hashLegacy(pin: String, salt: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$salt:1:$pin:daglog".toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun generateSalt(): String {
        val saltBytes = ByteArray(16)
        SecureRandom().nextBytes(saltBytes)
        return Base64.encodeToString(saltBytes, Base64.NO_WRAP)
    }

    fun hasPin(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_HASH) && prefs.contains(KEY_SALT)) return true
        val legacy = context.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE)
        return legacy.contains(KEY_HASH_1) && legacy.contains(KEY_SALT_1)
    }

    fun isDecoyPin(code: String): Boolean {
        return code == DECOY_PIN
    }

    fun savePin(context: Context, code: String) {
        val salt = generateSalt()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SALT, salt)
            .putString(KEY_HASH, hash(code, salt))
            .apply()
        // Clear old legacy prefs
        context.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun savePins(context: Context, code1: String, code2: String = "") {
        savePin(context, code1)
    }

    fun verifyPin(context: Context, code: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(KEY_SALT, null)
        val expected = prefs.getString(KEY_HASH, null)
        if (salt != null && expected != null) {
            return hash(code, salt) == expected
        }

        // Check legacy prefs and migrate seamlessly if valid
        val legacy = context.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE)
        val legSalt = legacy.getString(KEY_SALT_1, null)
        val legExpected = legacy.getString(KEY_HASH_1, null)
        if (legSalt != null && legExpected != null) {
            val matches = hashLegacy(code, legSalt) == legExpected
            if (matches) {
                savePin(context, code)
                return true
            }
        }
        return false
    }

    fun verifyCode1(context: Context, code1: String): Boolean {
        return verifyPin(context, code1)
    }

    fun verifyCode2(context: Context, code2: String): Boolean {
        return true
    }

    fun isBiometricEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_BIOMETRIC_ENABLED)) {
            return prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)
        }
        return context.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE)
            .getBoolean(KEY_BIOMETRIC_ENABLED, true)
    }

    fun setBiometricEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BIOMETRIC_ENABLED, enabled)
            .apply()
    }

    fun clearPin(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE).edit().clear().apply()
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
                .setTitle("Ontgrendel Mike Drop")
                .setSubtitle("Gebruik je vingerafdruk als alternatief voor je pincode")
                .setNegativeButtonText("Gebruik pincode")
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
    onVerifyPin: (String) -> Boolean = { false },
    onSavePin: (String) -> Unit = {},
    onUnlocked: () -> Unit,
    onDecoyUnlocked: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    // Backward-compatible parameters:
    onVerifyCode1: ((String) -> Boolean)? = null,
    onVerifyCode2: ((String) -> Boolean)? = null,
    onSavePins: ((String, String) -> Unit)? = null
) {
    val verifier: (String) -> Boolean = onVerifyCode1 ?: onVerifyPin
    val saver: (String) -> Unit = { code ->
        onSavePin(code)
        onSavePins?.invoke(code, "")
    }

    val bg = Color(0xFF000000)
    val accent = Color(0xFF0A84FF)
    val errorRed = Color(0xFFFF3B30)
    val muted = Color(0x99EBEBF5)
    val glassKey = Color(0x14FFFFFF)
    val glassKeyBorder = Color(0x21FFFFFF)

    var step by remember(mode) {
        mutableStateOf(
            when (mode) {
                PinMode.UNLOCK -> "unlock"
                PinMode.CHANGE -> "verifyOld"
                PinMode.SETUP -> "newCode"
            }
        )
    }
    var digits by remember { mutableStateOf("") }
    var pendingCode by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var autoPrompted by remember(mode) { mutableStateOf(false) }

    val activeLength = PinStore.PIN_LENGTH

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
                "unlock" -> {
                    if (PinStore.isDecoyPin(next)) {
                        digits = ""
                        if (onDecoyUnlocked != null) {
                            onDecoyUnlocked()
                        } else {
                            onUnlocked()
                        }
                    } else if (verifier(next)) {
                        digits = ""
                        onUnlocked()
                    } else {
                        errorMsg = "Pincode is onjuist. Probeer opnieuw."
                        digits = ""
                    }
                }
                "verifyOld" -> {
                    if (verifier(next)) {
                        digits = ""
                        step = "newCode"
                    } else {
                        errorMsg = "Huidige pincode klopt niet."
                        digits = ""
                    }
                }
                "newCode" -> {
                    if (PinStore.isDecoyPin(next)) {
                        errorMsg = "123456 is gereserveerd als decoy code. Kies een andere code."
                        digits = ""
                    } else {
                        pendingCode = next
                        digits = ""
                        step = "confirmCode"
                    }
                }
                "confirmCode" -> {
                    if (next == pendingCode) {
                        saver(next)
                        digits = ""
                        onUnlocked()
                    } else {
                        errorMsg = "Pincode komt niet overeen. Kies opnieuw."
                        pendingCode = ""
                        digits = ""
                        step = "newCode"
                    }
                }
            }
        }
    }

    val stepBadge = when (mode) {
        PinMode.SETUP -> if (step == "newCode") "STAP 1 VAN 2 · 6 CIJFERS" else "STAP 2 VAN 2 · BEVESTIGEN"
        PinMode.CHANGE -> when (step) {
            "verifyOld" -> "STAP 1 VAN 3 · HUIDIGE CODE"
            "newCode" -> "STAP 2 VAN 3 · NIEUWE CODE"
            else -> "STAP 3 VAN 3 · BEVESTIGEN"
        }
        else -> "TOEGANGSCODE · 6 CIJFERS"
    }

    val title = when (step) {
        "unlock" -> "Voer pincode in"
        "verifyOld" -> "Huidige pincode invoeren"
        "newCode" -> "Kies pincode (6 cijfers)"
        else -> "Bevestig pincode (6 cijfers)"
    }

    val subtitle = when {
        step == "unlock" && isRecordingActive ->
            "Opname loopt op de achtergrond gewoon door."
        step == "unlock" && biometricAvailable ->
            "Gebruik je vingerafdruk of voer je pincode in."
        step == "unlock" ->
            "Voer je 6-cijferige pincode in om te openen."
        step == "confirmCode" ->
            "Voer dezelfde 6 cijfers nog een keer in."
        else ->
            "Je pincode wordt versleuteld lokaal bewaard."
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
                    contentDescription = "Mike Drop logo",
                    modifier = Modifier.size(84.dp)
                )

                Spacer(modifier = Modifier.height(18.dp))
                Text(stepBadge, color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(title, color = Color(0xFFF5F5F7), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                Text(subtitle, color = muted, fontSize = 12.sp)

                Spacer(modifier = Modifier.height(26.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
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
