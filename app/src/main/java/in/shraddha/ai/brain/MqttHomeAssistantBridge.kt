package `in`.shraddha.ai.brain

import android.content.Context
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** TLS-only MQTT bridge. It publishes only to explicitly approved Home Assistant command topics. */
class MqttHomeAssistantBridge(context: Context) {
    data class Config(val brokerUrl: String, val username: String, val password: String, val baseTopic: String)
    private val store = EncryptedFeatureStore(context.applicationContext)

    fun saveConfig(brokerUrl: String, username: String, password: String, baseTopic: String): Result<Unit> =
        synchronized(connectionLock) {
            runCatching {
                val brokerInput = normalizeBrokerUrl(brokerUrl)
                val safeUsername = validateUsername(username)
                val safePassword = validatePassword(password)
                val topic = normalizeBaseTopic(baseTopic)
                // Never keep a live session authenticated with credentials that were just replaced.
                disconnect()
                store.put(CONFIG_KEY, JSONObject().put("brokerUrl", brokerInput).put("username", safeUsername)
                    .put("password", safePassword).put("baseTopic", topic).toString()).getOrThrow()
            }
        }

    fun loadConfig(): Result<Config?> = runCatching {
        val raw = store.get(CONFIG_KEY).getOrThrow()
        if (raw.isBlank()) null else JSONObject(raw).let {
            Config(
                normalizeBrokerUrl(it.getString("brokerUrl")),
                validateUsername(it.getString("username")),
                validatePassword(it.getString("password")),
                normalizeBaseTopic(it.getString("baseTopic"))
            )
        }
    }

    fun connect(onStatus: (String) -> Unit): Result<Unit> = synchronized(connectionLock) { runCatching {
        // Tear down any prior authenticated connection even if the saved config is now corrupt.
        disconnect()
        val config = loadConfig().getOrThrow() ?: error("Save MQTT broker settings first.")
        val client = MqttAsyncClient(config.brokerUrl, "shraddha-${UUID.randomUUID()}", MemoryPersistence())
        fun reportIfCurrent(message: String) {
            if (clientRef.get() === client) runCatching { onStatus(message) }
        }
        client.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String) {
                reportIfCurrent(if (reconnect) "MQTT TLS reconnected." else "MQTT TLS connected.")
            }
            override fun connectionLost(cause: Throwable?) {
                reportIfCurrent("MQTT connection lost. Check broker availability and TLS connectivity.")
            }
            override fun messageArrived(topic: String, message: MqttMessage) {
                reportIfCurrent("MQTT update received on ${topic.filterNot { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }.take(100)} (${message.payload.size} bytes).")
            }
            override fun deliveryComplete(token: IMqttDeliveryToken?) {
                reportIfCurrent("MQTT command delivery acknowledged by broker.")
            }
        })
        clientRef.set(client)
        val passwordChars = config.password.toCharArray()
        try {
            val options = MqttConnectOptions().apply {
                isCleanSession = true
                isAutomaticReconnect = true
                connectionTimeout = 10
                keepAliveInterval = 30
                userName = config.username
                password = passwordChars
            }
            passwordRef.set(passwordChars)
            client.connect(options, null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    // Keep the Paho-owned credential available for automatic TLS reconnects.
                    if (clientRef.get() === client) {
                        reportIfCurrent("MQTT TLS connection established.")
                    } else {
                        runCatching { client.disconnectForcibly(1_000L, 1_000L) }
                        runCatching { client.close() }
                        passwordRef.compareAndSet(passwordChars, null)
                        passwordChars.fill('\u0000')
                    }
                }
                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    passwordRef.compareAndSet(passwordChars, null)
                    passwordChars.fill('\u0000')
                    if (clientRef.compareAndSet(client, null)) {
                        runCatching { onStatus("MQTT TLS connection failed. Check broker availability and credentials.") }
                    }
                    runCatching { client.disconnectForcibly(1_000L, 1_000L) }
                    runCatching { client.close() }
                }
            })
            Unit
        } catch (error: Throwable) {
            passwordRef.compareAndSet(passwordChars, null)
            passwordChars.fill('\u0000')
            clientRef.compareAndSet(client, null)
            runCatching { client.disconnectForcibly(1_000L, 1_000L) }
            runCatching { client.close() }
            throw error
        }
    } }

    fun subscribeStateTopics(onStatus: (String) -> Unit): Result<Unit> = runCatching {
        synchronized(connectionLock) {
            val config = loadConfig().getOrThrow() ?: error("Save MQTT broker settings first.")
            val client = clientRef.get() ?: error("Connect to the MQTT broker first.")
            require(client.isConnected && clientRef.get() === client) {
                "MQTT broker is not connected."
            }
            client.subscribe("${config.baseTopic}/+/state", 1, null, object : IMqttActionListener {
                private fun report(message: String) {
                    if (clientRef.get() === client) runCatching { onStatus(message) }
                }
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    report("Subscribed to approved device state topics.")
                }
                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    report("MQTT subscription failed. Check broker connection and topic permissions.")
                }
            })
        }
    }

    fun publishCommand(deviceId: String, command: String, confirmed: Boolean, onStatus: (String) -> Unit): Result<Unit> = runCatching {
        require(confirmed) { "Explicit user confirmation is required before publishing a device command." }
        require(deviceId.matches(Regex("[A-Za-z0-9_-]{1,48}"))) { "Invalid MQTT device ID." }
        require(command in setOf("ON", "OFF", "TOGGLE")) { "MQTT command is not allowlisted." }
        synchronized(connectionLock) {
            val config = loadConfig().getOrThrow() ?: error("Save MQTT broker settings first.")
            val client = clientRef.get() ?: error("Connect to the MQTT broker first.")
            require(client.isConnected && clientRef.get() === client) {
                "MQTT broker is not connected."
            }
            val topic = "${config.baseTopic}/$deviceId/set"
            client.publish(topic, MqttMessage(command.toByteArray(Charsets.UTF_8)).apply { qos = 1; isRetained = false },
                null, object : IMqttActionListener {
                    private fun report(message: String) {
                        if (clientRef.get() === client) runCatching { onStatus(message) }
                    }
                    override fun onSuccess(asyncActionToken: IMqttToken?) {
                        report("MQTT broker acknowledged command publication to $topic; device execution is not yet confirmed.")
                    }
                    override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                        report("MQTT publish failed. Check the broker connection and topic permissions.")
                    }
                })
        }
    }

    fun disconnect() = synchronized(connectionLock) {
        clientRef.getAndSet(null)?.let { client ->
            runCatching { client.disconnectForcibly(1_000L, 1_000L) }
            runCatching { client.close() }
        }
        passwordRef.getAndSet(null)?.fill('\u0000')
    }
    fun clearConfig(): Result<Unit> = synchronized(connectionLock) {
        runCatching {
            disconnect()
            check(store.remove(CONFIG_KEY)) { "Could not clear MQTT settings." }
        }
    }

    private fun normalizeBrokerUrl(value: String): String {
        val input = value.trim()
        require(input.length in 10..500 && input.none {
            it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
                Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
        }) { "MQTT broker URL is invalid." }
        val uri = URI(input)
        require(uri.scheme.equals("ssl", true) && !uri.host.isNullOrBlank() &&
            uri.port in 1..65535 && uri.rawAuthority.equals("${uri.host}:${uri.port}", true) &&
            uri.userInfo == null && uri.query == null && uri.fragment == null &&
            uri.path.isNullOrBlank()
        ) { "MQTT broker must use a TLS origin with an explicit valid port and no path or credentials." }
        return "ssl://${uri.host}:${uri.port}"
    }

    private fun validateUsername(value: String): String {
        val username = value.trim()
        require(username.isNotBlank() && username.length <= 128 &&
            username.none { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }) {
            "MQTT username is invalid."
        }
        return username
    }

    private fun validatePassword(value: String): String {
        require(value.length in 8..512 &&
            value.none { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }) {
            "MQTT password is invalid."
        }
        return value
    }

    private fun normalizeBaseTopic(value: String): String {
        val topic = value.trim().trim('/')
        require(topic.matches(Regex("[A-Za-z0-9_/-]{1,120}")) && !topic.contains("//")) { "MQTT base topic is invalid." }
        require(topic.split('/').none { it == "+" || it == "#" || it == "." || it == ".." }) { "MQTT base topic cannot contain wildcards or traversal segments." }
        return topic
    }

    companion object {
        private const val CONFIG_KEY = "mqtt_home_assistant_config_v1"
        // Serialize concurrent connect/disconnect requests from different screens.
        private val connectionLock = Any()
        // One process-wide connection so the privacy emergency stop can close it from any screen.
        private val clientRef = AtomicReference<MqttAsyncClient?>(null)
        private val passwordRef = AtomicReference<CharArray?>(null)
    }
}
