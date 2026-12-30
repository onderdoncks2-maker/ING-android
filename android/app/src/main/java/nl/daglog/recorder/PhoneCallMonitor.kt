package nl.daglog.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CallLog
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

data class CallEndedEvent(
    val direction: String, // "incoming", "outgoing", "missed", ""
    val startMs: Long,
    val endMs: Long,
    val wasAnswered: Boolean
)

data class CallLogDetails(
    val direction: String,
    val phoneNumber: String,
    val startMs: Long,
    val endMs: Long
)

class PhoneCallMonitor(
    private val context: Context,
    private val onCallStarted: (direction: String) -> Unit,
    private val onCallEnded: (CallEndedEvent) -> Unit
) {
    private val telephonyManager = runCatching {
        context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    }.getOrNull()

    private var registered = false
    private var api31Callback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyListener: PhoneStateListener? = null

    private var activeCall = false
    private var sawRinging = false
    private var wasOffhook = false
    private var direction = ""
    private var callStartMs = 0L

    fun start() {
        if (registered || telephonyManager == null || !hasPhoneStatePermission(context)) return
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = CallStateCallbackApi31 { state -> handleCallState(state) }
                api31Callback = cb
                telephonyManager?.registerTelephonyCallback(context.mainExecutor, cb)
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        handleCallState(state)
                    }
                }
                legacyListener = listener
                @Suppress("DEPRECATION")
                telephonyManager?.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            }
            true
        }.getOrDefault(false)
        registered = ok
    }

    fun stop() {
        if (!registered || telephonyManager == null) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = api31Callback as? TelephonyCallback
                if (cb != null) telephonyManager?.unregisterTelephonyCallback(cb)
            } else {
                @Suppress("DEPRECATION")
                legacyListener?.let {
                    telephonyManager?.listen(it, PhoneStateListener.LISTEN_NONE)
                }
            }
        }
        api31Callback = null
        legacyListener = null
        registered = false
        resetState()
    }

    private fun resetState() {
        activeCall = false
        sawRinging = false
        wasOffhook = false
        direction = ""
        callStartMs = 0L
    }

    private fun handleCallState(state: Int) {
        val now = System.currentTimeMillis()
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                if (!activeCall) {
                    activeCall = true
                    sawRinging = true
                    wasOffhook = false
                    direction = "incoming"
                    callStartMs = now
                    onCallStarted("incoming")
                }
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (!activeCall) {
                    activeCall = true
                    sawRinging = false
                    wasOffhook = true
                    direction = "outgoing"
                    callStartMs = now
                    onCallStarted("outgoing")
                } else if (!wasOffhook) {
                    wasOffhook = true
                    callStartMs = now
                    if (direction.isBlank()) direction = if (sawRinging) "incoming" else "outgoing"
                }
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                if (activeCall) {
                    val finalDir = when {
                        sawRinging && !wasOffhook -> "missed"
                        direction.isNotBlank() -> direction
                        else -> if (sawRinging) "incoming" else "outgoing"
                    }
                    val start = if (callStartMs > 0L) callStartMs else now
                    val answered = wasOffhook
                    resetState()
                    onCallEnded(
                        CallEndedEvent(
                            direction = finalDir,
                            startMs = start,
                            endMs = now.coerceAtLeast(start),
                            wasAnswered = answered
                        )
                    )
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class CallStateCallbackApi31(
        private val onState: (Int) -> Unit
    ) : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            onState(state)
        }
    }

    companion object {
        fun hasPhoneStatePermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun hasCallLogPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALL_LOG
            ) == PackageManager.PERMISSION_GRANTED
        }

        @SuppressLint("MissingPermission")
        fun lookupLatestCallLog(
            context: Context,
            approxStartMs: Long,
            fallbackDirection: String
        ): CallLogDetails? {
            if (!hasCallLogPermission(context)) return null
            return runCatching {
                val projection = arrayOf(
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE,
                    CallLog.Calls.DURATION
                )
                val selection = "${CallLog.Calls.DATE} >= ?"
                val selectionArgs = arrayOf((approxStartMs - 20_000L).toString())
                val sortOrder = "${CallLog.Calls.DATE} DESC"

                context.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                    val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                    val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                    val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)

                    val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                    val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else -1
                    val dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else approxStartMs
                    val durationSec = if (durIdx >= 0) cursor.getLong(durIdx).coerceAtLeast(0L) else 0L

                    val dir = when (type) {
                        CallLog.Calls.INCOMING_TYPE -> "incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                        CallLog.Calls.MISSED_TYPE,
                        CallLog.Calls.REJECTED_TYPE -> "missed"
                        else -> fallbackDirection
                    }
                    CallLogDetails(
                        direction = dir,
                        phoneNumber = number,
                        startMs = dateMs,
                        endMs = if (durationSec > 0L) dateMs + durationSec * 1000L else dateMs
                    )
                }
            }.getOrNull()
        }
    }
}
