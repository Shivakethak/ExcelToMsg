package com.exceltomsg.app.sms

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

sealed class SmsResult {
    data object Success : SmsResult()
    data class Failure(val reason: String) : SmsResult()
}

class DirectSmsDispatcher(private val context: Context) {

    companion object {
        private const val ACTION_SMS_SENT = "com.exceltomsg.app.ACTION_SMS_SENT"
        private const val EXTRA_TOKEN = "extra_token"
        private const val SEND_TIMEOUT_MS = 25_000L
        private val requestCounter = AtomicInteger(1)
    }

    private data class PendingSend(
        val remainingParts: AtomicInteger,
        val deferred: CompletableDeferred<SmsResult>
    )

    private val inFlight = ConcurrentHashMap<Int, PendingSend>()
    private var receiverRegistered = false

    private val sentReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val token = intent?.getIntExtra(EXTRA_TOKEN, -1) ?: -1
            val pending = inFlight[token] ?: return

            if (resultCode == Activity.RESULT_OK) {
                if (pending.remainingParts.decrementAndGet() <= 0) {
                    inFlight.remove(token)
                    pending.deferred.complete(SmsResult.Success)
                }
            } else {
                inFlight.remove(token)
                pending.deferred.complete(SmsResult.Failure(describeResultCode(resultCode)))
            }
        }
    }

    fun startSession() {
        if (!receiverRegistered) {
            val filter = IntentFilter(ACTION_SMS_SENT)
            ContextCompat.registerReceiver(
                context,
                sentReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    fun endSession() {
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(sentReceiver)
            } catch (_: IllegalArgumentException) {
            }
            receiverRegistered = false
        }
        inFlight.values.forEach { it.deferred.cancel() }
        inFlight.clear()
    }

    suspend fun sendSms(rawPhone: String, message: String): SmsResult {
        val phone = sanitizePhoneNumber(rawPhone)
        if (phone.isBlank()) {
            return SmsResult.Failure("Invalid or empty phone number")
        }
        if (message.isBlank()) {
            return SmsResult.Failure("Message is empty")
        }

        val smsManager = getSmsManager()
            ?: return SmsResult.Failure("SMS service unavailable on this device")

        val parts = smsManager.divideMessage(message)
        if (parts.isNullOrEmpty()) {
            return SmsResult.Failure("Failed to split message")
        }

        val token = requestCounter.incrementAndGet()
        val deferred = CompletableDeferred<SmsResult>()
        inFlight[token] = PendingSend(AtomicInteger(parts.size), deferred)

        return try {
            if (parts.size == 1) {
                val sentIntent = createSentPendingIntent(token, 0)
                smsManager.sendTextMessage(phone, null, parts[0], sentIntent, null)
            } else {
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                for (i in parts.indices) {
                    sentIntents.add(createSentPendingIntent(token, i))
                }
                smsManager.sendMultipartTextMessage(phone, null, parts, sentIntents, null)
            }

            withTimeoutOrNull(SEND_TIMEOUT_MS) {
                deferred.await()
            } ?: SmsResult.Failure("Timed out waiting for carrier confirmation")
        } catch (se: SecurityException) {
            SmsResult.Failure("SEND_SMS permission denied")
        } catch (e: Exception) {
            SmsResult.Failure(e.localizedMessage ?: "Failed to send SMS")
        } finally {
            inFlight.remove(token)
        }
    }

    private fun createSentPendingIntent(token: Int, partIndex: Int): PendingIntent {
        val intent = Intent(ACTION_SMS_SENT).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_TOKEN, token)
            putExtra("part_index", partIndex)
        }
        val reqCode = ((token * 31) + partIndex) and 0x7FFFFFFF
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun getSmsManager(): SmsManager? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
    }

    private fun describeResultCode(code: Int): String = when (code) {
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "Generic carrier failure"
        SmsManager.RESULT_ERROR_NO_SERVICE -> "No cellular service"
        SmsManager.RESULT_ERROR_NULL_PDU -> "Null PDU error"
        SmsManager.RESULT_ERROR_RADIO_OFF -> "Cellular radio is off / Airplane mode"
        SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "SMS rate limit exceeded"
        else -> "Send error (code $code)"
    }
}

fun sanitizePhoneNumber(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val hasLeadingPlus = trimmed.startsWith("+")
    val digits = trimmed.filter { it.isDigit() }
    if (digits.length < 5) return ""
    return if (hasLeadingPlus) "+$digits" else digits
}

fun launchSmsComposer(context: Context, rawPhone: String, message: String): Result<Unit> {
    val phone = sanitizePhoneNumber(rawPhone)
    if (phone.isBlank()) return Result.failure(IllegalArgumentException("Invalid phone number"))
    val intent = Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("smsto:${Uri.encode(phone)}")
        putExtra("sms_body", message)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }
}

fun launchWhatsAppChat(context: Context, rawPhone: String, message: String): Result<Unit> {
    val digits = rawPhone.filter { it.isDigit() }
    if (digits.length < 7) return Result.failure(IllegalArgumentException("Include country code for WhatsApp"))
    val uri = Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }
}
