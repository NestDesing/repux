package ee.kytt.androidnotificationlistener.service

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import ee.kytt.androidnotificationlistener.Constants.PREFS_NAME
import ee.kytt.androidnotificationlistener.Constants.PREF_TELEGRAM_BOT_TOKEN
import ee.kytt.androidnotificationlistener.Constants.PREF_TELEGRAM_HOST
import ee.kytt.androidnotificationlistener.Constants.WHATSAPP_ID_PREFIX
import ee.kytt.androidnotificationlistener.data.Notification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

class TelegramNotifier(private val context: Context) {

    private val client = OkHttpClient()

    companion object {
        private const val TAG = "TelegramNotifier"
        private const val WHATSAPP_PACKAGE = "com.whatsapp"
        const val DEFAULT_HOST = "https://api.telegram.org"
        private const val ACTION_WAIT_GAS_URL = "WAIT_GAS_URL"
        private const val PREF_TELEGRAM_USERS = "telegram_users"
    }

    data class TelegramUser(
        val chatId: String,
        val username: String,
        val avatar: String,
        val activate: Boolean,
        val whatsappTelegramEnabled: Boolean,
        val gasEnabled: Boolean,
        val gasUrl: String,
        val action1: String
    )

    // ================================================================
    // USUARIOS
    // ================================================================

    private fun getUsers(): JSONArray {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_TELEGRAM_USERS, "")?.trim().orEmpty()
        return if (raw.isBlank()) JSONArray() else try {
            JSONArray(raw)
        } catch (e: Exception) {
            Log.e(TAG, "Error leyendo usuarios Telegram", e)
            JSONArray()
        }
    }

    private fun saveUsers(users: JSONArray) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(PREF_TELEGRAM_USERS, users.toString())
        }
    }

    fun getUser(chatId: String): TelegramUser? {
        if (chatId.isBlank()) return null
        val users = getUsers()
        for (i in 0 until users.length()) {
            val obj = users.optJSONObject(i) ?: continue
            if (obj.optString("chatId", "") == chatId) {
                return TelegramUser(
                    chatId = chatId,
                    username = obj.optString("username", ""),
                    avatar = obj.optString("avatar", ""),
                    activate = obj.optBoolean("activate", false),
                    whatsappTelegramEnabled = obj.optBoolean("whatsappTelegramEnabled", false),
                    gasEnabled = obj.optBoolean("gasEnabled", false),
                    gasUrl = obj.optString("gasUrl", ""),
                    action1 = obj.optString("action_1", "")
                )
            }
        }
        return null
    }

    fun isAuthorized(chatId: String): Boolean {
        val user = getUser(chatId)
        return user != null && user.activate
    }

    // ================================================================
    // USUARIOS PENDIENTES
    // ================================================================

    fun getPendingUsers(): List<TelegramUser> {
        val result = mutableListOf<TelegramUser>()
        val users = getUsers()
        for (i in 0 until users.length()) {
            val obj = users.optJSONObject(i) ?: continue
            val activate = obj.optBoolean("activate", false)
            val action1 = obj.optString("action_1", "").trim()
            if (!activate && action1.isNotBlank() && action1 != ACTION_WAIT_GAS_URL) {
                result.add(TelegramUser(
                    chatId = obj.optString("chatId", ""),
                    username = obj.optString("username", ""),
                    avatar = obj.optString("avatar", ""),
                    activate = false,
                    whatsappTelegramEnabled = false,
                    gasEnabled = false,
                    gasUrl = "",
                    action1 = action1
                ))
            }
        }
        return result
    }

    // ================================================================
    // PIN
    // ================================================================

    private fun generateUserPin(): String = (1000..9999).random().toString()

    fun registerNewPendingUser(chatId: String, username: String, avatar: String): String {
        if (chatId.isBlank()) return ""
        val existing = getUser(chatId)
        if (existing != null) return existing.action1

        val pin = generateUserPin()
        val users = getUsers()
        val displayUsername = username.trim().ifBlank { chatId }

        val user = JSONObject()
            .put("chatId", chatId)
            .put("username", displayUsername)
            .put("avatar", avatar.trim())
            .put("activate", false)
            .put("whatsappTelegramEnabled", false)
            .put("gasEnabled", false)
            .put("gasUrl", "")
            .put("action_1", pin)

        users.put(user)
        saveUsers(users)
        Log.d(TAG, "Usuario pendiente creado: $chatId PIN=$pin")
        return pin
    }

    // ================================================================
    // ACTUALIZAR IDENTIDAD
    // ================================================================

    private fun updateIdentity(chatId: String, username: String, avatar: String) {
        val users = getUsers()
        for (i in 0 until users.length()) {
            val obj = users.optJSONObject(i) ?: continue
            if (obj.optString("chatId", "") == chatId) {
                if (username.isNotBlank()) obj.put("username", username)
                if (avatar.isNotBlank()) obj.put("avatar", avatar)
                users.put(i, obj)
                saveUsers(users)
                return
            }
        }
    }

    // ================================================================
    // ACTIVAR USUARIO
    // ================================================================

    fun activateUser(chatId: String, username: String, avatar: String) {
        val users = getUsers()
        for (i in 0 until users.length()) {
            val obj = users.optJSONObject(i) ?: continue
            if (obj.optString("chatId", "") == chatId) {
                val finalUsername = username.trim().ifBlank { obj.optString("username", "") }.ifBlank { chatId }
                val finalAvatar = avatar.trim().ifBlank { obj.optString("avatar", "") }
                obj.put("username", finalUsername)
                obj.put("avatar", finalAvatar)
                obj.put("activate", true)
                obj.put("action_1", "")
                obj.put("whatsappTelegramEnabled", obj.optBoolean("whatsappTelegramEnabled", false))
                obj.put("gasEnabled", obj.optBoolean("gasEnabled", false))
                obj.put("gasUrl", obj.optString("gasUrl", ""))
                users.put(i, obj)
                saveUsers(users)
                Log.d(TAG, "Usuario AUTORIZADO: $chatId")
                return
            }
        }
    }

    // ================================================================
    // ACTION_1
    // ================================================================

    fun setAction1(chatId: String, value: String) {
        val user = getUser(chatId)
        if (user == null || !user.activate) return
        updateUserField(chatId, "action_1", value)
    }

    fun clearAction1(chatId: String) = setAction1(chatId, "")

    fun isWaitingGasUrl(chatId: String): Boolean {
        val user = getUser(chatId) ?: return false
        return user.activate && user.action1 == ACTION_WAIT_GAS_URL
    }

    // ================================================================
    // ACTUALIZAR CAMPO
    // ================================================================

    private fun updateUserField(chatId: String, field: String, value: Any) {
        val user = getUser(chatId)
        if (user == null || !user.activate) return

        val users = getUsers()
        for (i in 0 until users.length()) {
            val obj = users.optJSONObject(i) ?: continue
            if (obj.optString("chatId", "") == chatId) {
                obj.put(field, value)
                users.put(i, obj)
                saveUsers(users)
                return
            }
        }
    }

    // ================================================================
    // WHATSAPP
    // ================================================================

    fun isWhatsAppTelegramEnabled(chatId: String): Boolean =
        getUser(chatId)?.takeIf { it.activate }?.whatsappTelegramEnabled ?: false

    fun setWhatsAppEnabled(chatId: String, enabled: Boolean) {
        if (!isAuthorized(chatId)) return
        updateUserField(chatId, "whatsappTelegramEnabled", enabled)
    }

    // ================================================================
    // GAS
    // ================================================================

    fun isGasEnabled(chatId: String): Boolean =
        getUser(chatId)?.takeIf { it.activate }?.gasEnabled ?: false

    fun setGasEnabled(chatId: String, enabled: Boolean) {
        if (!isAuthorized(chatId)) return
        updateUserField(chatId, "gasEnabled", enabled)
    }

    fun setGasUrl(chatId: String, url: String) {
        if (!isAuthorized(chatId)) return
        updateUserField(chatId, "gasUrl", url.trim())
    }

    // ================================================================
    // VALIDAR URL GAS
    // ================================================================

    fun isValidGasUrl(value: String): Boolean {
        return try {
            val uri = URI(value.trim())
            val scheme = uri.scheme?.lowercase()
            !uri.host.isNullOrBlank() && (scheme == "http" || scheme == "https")
        } catch (e: Exception) { false }
    }

    // ================================================================
    // AVATAR TELEGRAM
    // ================================================================

    suspend fun getTelegramAvatarUrl(userId: String, host: String, botToken: String): String {
        if (userId.isBlank() || botToken.isBlank()) return ""

        return try {
            val cleanHost = host.trim().removeSuffix("/")
            val photosUrl = "$cleanHost/bot$botToken/getUserProfilePhotos?user_id=$userId&limit=1"
            val photosRequest = Request.Builder().url(photosUrl).get().build()

            val photosJson = withContext(Dispatchers.IO) {
                client.newCall(photosRequest).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()
                }
            } ?: return ""

            val photos = JSONObject(photosJson)
            if (!photos.optBoolean("ok", false)) return ""

            val result = photos.optJSONObject("result") ?: return ""
            val photoArray = result.optJSONArray("photos") ?: return ""
            if (photoArray.length() == 0) return ""

            val sizes = photoArray.optJSONArray(0) ?: return ""
            if (sizes.length() == 0) return ""

            val photo = sizes.optJSONObject(sizes.length() - 1) ?: return ""
            val fileId = photo.optString("file_id", "")
            if (fileId.isBlank()) return ""

            val fileUrl = "$cleanHost/bot$botToken/getFile?file_id=$fileId"
            val fileRequest = Request.Builder().url(fileUrl).get().build()

            val fileJson = withContext(Dispatchers.IO) {
                client.newCall(fileRequest).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()
                }
            } ?: return ""

            val fileObject = JSONObject(fileJson)
            if (!fileObject.optBoolean("ok", false)) return ""

            val fileResult = fileObject.optJSONObject("result") ?: return ""
            val filePath = fileResult.optString("file_path", "")
            if (filePath.isBlank()) return ""

            "$cleanHost/file/bot$botToken/$filePath"
        } catch (e: Exception) {
            Log.e(TAG, "No fue posible obtener avatar de Telegram", e)
            ""
        }
    }

    // ================================================================
    // ENVÍO GENERAL DE NOTIFICACIÓN
    // ================================================================

    suspend fun sendNotification(notification: Notification) {
        val users = getUsers()
        if (users.length() == 0) return

        if (notification.packageName == WHATSAPP_PACKAGE) {
            sendWhatsAppToTelegramUsers(notification, users)
        }
        sendNotificationToGasUsers(notification, users)
    }

    suspend fun sendWhatsAppNotification(notification: Notification) = sendNotification(notification)

    // ================================================================
    // TELEGRAM WHATSAPP
    // ================================================================

    private suspend fun sendWhatsAppToTelegramUsers(notification: Notification, users: JSONArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val botToken = prefs.getString(PREF_TELEGRAM_BOT_TOKEN, "")?.trim().orEmpty()
        val host = prefs.getString(PREF_TELEGRAM_HOST, DEFAULT_HOST)?.trim()?.removeSuffix("/").orEmpty()

        if (botToken.isBlank()) return

        val waId = createWhatsAppId(notification.key)
        val userName = notification.title.trim().ifBlank { "Usuario WhatsApp" }
        val messageBody = notification.description().trim().ifBlank { "(Notificación sin texto)" }

        val text = buildString {
            append("📱 WhatsApp\n")
            append("👤 ")
            append(userName)
            append("\n\n")
            append(messageBody)
        }

        val replyMarkup = JSONObject().put("inline_keyboard",
            JSONArray().put(JSONArray().put(JSONObject()
                .put("text", "↩️ $userName")
                .put("callback_data", "/resp ${waId ?: ""}")
            ))
        )

        val payload = JSONObject().put("text", text).put("reply_markup", replyMarkup)

        for (i in 0 until users.length()) {
            val user = users.optJSONObject(i) ?: continue
            val chatId = user.optString("chatId", "")
            val activate = user.optBoolean("activate", false)
            val enabled = user.optBoolean("whatsappTelegramEnabled", false)

            if (chatId.isBlank() || !activate || !enabled) continue

            try {
                sendMessage(host, botToken, chatId, payload)
            } catch (e: Exception) {
                Log.e(TAG, "Error enviando WhatsApp a Telegram: $chatId", e)
            }
        }
    }

    // ================================================================
    // NOTIFICACIÓN → JSON COMPLETO
    // ================================================================

    private fun notificationToJson(notification: Notification): JSONObject {
        return JSONObject()
            .put("id", notification.id)
            .put("packageName", notification.packageName)
            .put("key", notification.key)
            .put("title", notification.title)
            .put("text", notification.text)
            .put("subText", notification.subText)
            .put("bigText", notification.bigText)
            .put("category", notification.category)
            .put("time", notification.time)
    }

    // ================================================================
    // NOTIFICACIÓN → GAS
    // ================================================================

    private suspend fun sendNotificationToGasUsers(notification: Notification, users: JSONArray) {
        val payload = notificationToJson(notification)

        for (i in 0 until users.length()) {
            val user = users.optJSONObject(i) ?: continue
            val chatId = user.optString("chatId", "")
            val activate = user.optBoolean("activate", false)
            val gasEnabled = user.optBoolean("gasEnabled", false)
            val gasUrl = user.optString("gasUrl", "").trim()

            if (chatId.isBlank() || !activate || !gasEnabled || gasUrl.isBlank()) continue
            if (!isValidGasUrl(gasUrl)) {
                Log.w(TAG, "URL GAS inválida para usuario $chatId: $gasUrl")
                continue
            }

            try {
                sendToGas(gasUrl, payload)
            } catch (e: Exception) {
                Log.e(TAG, "Error enviando notificación a GAS para $chatId", e)
            }
        }
    }

    // ================================================================
    // POST A GOOGLE APPS SCRIPT
    // ================================================================

    private suspend fun sendToGas(url: String, payload: JSONObject) {
        withContext(Dispatchers.IO) {
            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url(url).post(body).build()

            client.newCall(request).execute().use { response ->
                val responseText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}: $responseText")
                }
                Log.d(TAG, "Notificación enviada correctamente a GAS")
            }
        }
    }

    // ================================================================
    // CREAR ID WHATSAPP
    // ================================================================

    fun createWhatsAppId(key: String?): String? {
        if (key.isNullOrBlank()) return null
        val parts = key.split("|")
        if (parts.size < 5) return null

        var uniqueValue = parts[3]
            .replace("\\n", "")
            .replace("\n", "")
            .trim()

        if (uniqueValue.isBlank() || uniqueValue.equals("null", ignoreCase = true)) return null

        val hash = sha256(uniqueValue)
        return WHATSAPP_ID_PREFIX + hash
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ================================================================
    // MENÚ PRINCIPAL
    // ================================================================

    suspend fun sendMainMenu(chatId: String) {
        if (!isAuthorized(chatId)) return
        val keyboard = JSONArray().put(JSONArray().put("📱 WhatsApp").put("☁️ GAS"))
        sendKeyboardMessage(chatId,
            "🤖 Walution Listener\n\nSelecciona una opción:",
            keyboard
        )
    }

    // ================================================================
    // MENÚ WHATSAPP
    // ================================================================

    suspend fun sendWhatsAppMenu(chatId: String) {
        if (!isAuthorized(chatId)) return
        val enabled = isWhatsAppTelegramEnabled(chatId)
        val estado = if (enabled) "🟢 ACTIVADAS" else "🔴 DESACTIVADAS"
        sendKeyboardMessage(chatId,
            "📱 Configuración WhatsApp\n\nNotificaciones a Telegram:\n$estado\n\nSelecciona una opción:",
            whatsappKeyboard()
        )
    }

    // ================================================================
    // MENÚ GAS
    // ================================================================

    suspend fun sendGasMenu(chatId: String) {
        if (!isAuthorized(chatId)) return
        val user = getUser(chatId) ?: return
        val estado = if (user.gasEnabled) "🟢 ACTIVADO" else "🔴 DESACTIVADO"
        val urlText = if (user.gasUrl.isBlank()) "❌ No configurada" else user.gasUrl
        sendKeyboardMessage(chatId,
            "☁️ Configuración Google Apps Script\n\nEnvío de notificaciones:\n$estado\n\nURL configurada:\n$urlText",
            gasKeyboard()
        )
    }

    // ================================================================
    // ESTADO WHATSAPP
    // ================================================================

    suspend fun sendWhatsAppStatus(chatId: String) {
        if (!isAuthorized(chatId)) return
        val enabled = isWhatsAppTelegramEnabled(chatId)
        val text = if (enabled) {
            "📱 WhatsApp\n\n🟢 Las notificaciones a Telegram están ACTIVADAS."
        } else {
            "📱 WhatsApp\n\n🔴 Las notificaciones a Telegram están DESACTIVADAS."
        }
        sendKeyboardMessage(chatId, text, whatsappKeyboard())
    }

    // ================================================================
    // SOLICITAR URL GAS
    // ================================================================

    suspend fun requestGasUrl(chatId: String) {
        if (!isAuthorized(chatId)) return
        setAction1(chatId, ACTION_WAIT_GAS_URL)
        sendKeyboardMessage(chatId,
            "☁️ GAS\n\nDigite una URL válida de Google Apps Script.\n\nEjemplo:\nhttps://script.google.com/macros/s/XXXXXXXX/exec\n\nLa URL actual será reemplazada.",
            gasKeyboard()
        )
    }

    suspend fun sendGasUrl(chatId: String) = requestGasUrl(chatId)

    // ================================================================
    // KEYBOARD WHATSAPP
    // ================================================================

    private fun whatsappKeyboard(): JSONArray {
        return JSONArray()
            .put(JSONArray().put("🔔 Activar").put("🔕 Desactivar"))
            .put(JSONArray().put("⬅️ Back").put("📊 Estado"))
    }

    // ================================================================
    // KEYBOARD GAS
    // ================================================================

    private fun gasKeyboard(): JSONArray {
        return JSONArray()
            .put(JSONArray().put("📤 Activar").put("🔕 Desactivar"))
            .put(JSONArray().put("⬅️ Back").put("🌐 URL"))
    }

    // ================================================================
    // ENVIAR KEYBOARD
    // ================================================================

    private suspend fun sendKeyboardMessage(chatId: String, text: String, keyboard: JSONArray) {
        if (!isAuthorized(chatId)) return

        val replyMarkup = JSONObject()
            .put("keyboard", keyboard)
            .put("resize_keyboard", true)
            .put("is_persistent", true)

        val payload = JSONObject()
            .put("text", text)
            .put("reply_markup", replyMarkup)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val token = prefs.getString(PREF_TELEGRAM_BOT_TOKEN, "")?.trim().orEmpty()
        val host = prefs.getString(PREF_TELEGRAM_HOST, DEFAULT_HOST)?.trim()?.removeSuffix("/").orEmpty()

        if (token.isBlank()) return
        sendMessage(host, token, chatId, payload)
    }

    // ================================================================
    // SEND MESSAGE
    // ================================================================

    private suspend fun sendMessage(host: String, botToken: String, chatId: String, payload: JSONObject) {
        withContext(Dispatchers.IO) {
            val url = "$host/bot$botToken/sendMessage"
            val bodyJson = JSONObject(payload.toString()).put("chat_id", chatId)

            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}: ${response.body?.string().orEmpty()}")
                }
            }
        }
    }
}