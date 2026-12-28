package app.ondara.core.connect.protocol

import java.util.Base64
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Resultado de decodificar: el mensaje ya validado o el [ErrorCode] con el que se rechaza. */
sealed interface Decoded<out T> {
    data class Ok<T>(val value: T) : Decoded<T>
    data class Rejected(val code: String) : Decoded<Nothing>
}

/**
 * JSON del protocolo: tipo en `t`, campos desconocidos ignorados (compatibilidad con versiones menores), nulos
 * omitidos. Un `t` desconocido → `unknown_type`; JSON roto o tipos equivocados → `bad_message`; fuera de rango →
 * `invalid`. Nunca lanza.
 */
object ConnectJson {
    val json = Json {
        classDiscriminator = "t"
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val handshakeTypes = typesOf(Handshake.serializer())
    private val commandTypes = typesOf(Command.serializer())
    private val eventTypes = typesOf(Event.serializer())

    fun encode(message: Handshake): String = json.encodeToString(Handshake.serializer(), message)
    fun encode(message: Command): String = json.encodeToString(Command.serializer(), message)
    fun encode(message: Event): String = json.encodeToString(Event.serializer(), message)

    fun decodeHandshake(text: String): Decoded<Handshake> = decode(text, Handshake.serializer(), handshakeTypes, Validation::handshake)
    fun decodeCommand(text: String): Decoded<Command> = decode(text, Command.serializer(), commandTypes, Validation::command)
    fun decodeEvent(text: String): Decoded<Event> = decode(text, Event.serializer(), eventTypes, Validation::event)

    private fun <T> decode(text: String, serializer: KSerializer<T>, types: Set<String>, validate: (T) -> String?): Decoded<T> {
        val type = typeOf(text) ?: return Decoded.Rejected(ErrorCode.BAD_MESSAGE)
        if (type !in types) return Decoded.Rejected(ErrorCode.UNKNOWN_TYPE)
        val value = try {
            json.decodeFromString(serializer, text)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return Decoded.Rejected(ErrorCode.BAD_MESSAGE)
        return validate(value)?.let { Decoded.Rejected(it) } ?: Decoded.Ok(value)
    }

    /** Valor de `t` de un objeto JSON, o `null` si el texto no es un objeto con `t` de texto. */
    private fun typeOf(text: String): String? = try {
        ((json.parseToJsonElement(text) as? JsonObject)?.get("t") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    } catch (_: SerializationException) {
        null
    } catch (_: StackOverflowError) {
        null
    }

    /** Nombres de los subtipos de una jerarquía sellada (los mismos `t` que se aceptan). */
    private fun typesOf(serializer: KSerializer<*>): Set<String> {
        val subtypes = serializer.descriptor.getElementDescriptor(1)
        return (0 until subtypes.elementsCount).map(subtypes::getElementName).toSet()
    }
}

internal fun ByteArray.b64(): String = Base64.getEncoder().encodeToString(this)

internal fun String.unb64(): ByteArray = Base64.getDecoder().decode(this)
