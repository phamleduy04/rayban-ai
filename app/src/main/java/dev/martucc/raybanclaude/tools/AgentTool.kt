package dev.martucc.raybanclaude.tools

/** Cosa restituisce uno strumento a Claude. */
sealed interface ToolOutput {
  data class Text(val text: String, val error: Boolean = false) : ToolOutput

  /** Foto JPEG dagli occhiali, con una nota opzionale. */
  class Image(val jpeg: ByteArray, val note: String? = null) : ToolOutput
}

fun ok(text: String): ToolOutput = ToolOutput.Text(text)

fun fail(text: String): ToolOutput = ToolOutput.Text(text, error = true)

/** Un parametro di uno strumento (JSON Schema minimale). */
data class Param(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean = false,
    val enum: List<String>? = null,
)

fun str(name: String, description: String, required: Boolean = false, enum: List<String>? = null) =
    Param(name, "string", description, required, enum)

fun int(name: String, description: String, required: Boolean = false) =
    Param(name, "integer", description, required)

fun bool(name: String, description: String, required: Boolean = false) =
    Param(name, "boolean", description, required)

/** Argomenti passati da Claude a uno strumento. */
class Args(private val map: Map<String, Any?>) {
  fun str(key: String): String? = map[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

  fun int(key: String): Int? =
      when (val v = map[key]) {
        is Number -> v.toInt()
        is String -> v.trim().toDoubleOrNull()?.toInt()
        else -> null
      }

  fun bool(key: String): Boolean? =
      when (val v = map[key]) {
        is Boolean -> v
        is String -> v.equals("true", ignoreCase = true)
        else -> null
      }

  /** Un parametro oggetto come JSON (Claude a volte manda un oggetto, a volte una stringa). */
  fun json(key: String): String? =
      when (val v = map[key]) {
        null -> null
        is Map<*, *> -> org.json.JSONObject(v).toString()
        else -> v.toString().trim().takeIf { it.isNotEmpty() }
      }

  override fun toString(): String = map.toString()
}

/** Uno strumento che gira sul telefono e che Claude puo' usare. */
class AgentTool(
    val name: String,
    val description: String,
    val params: List<Param> = emptyList(),
    /** Testo da mostrare nell'app mentre lo strumento lavora. */
    val status: String? = null,
    val run: suspend (Args) -> ToolOutput,
)
