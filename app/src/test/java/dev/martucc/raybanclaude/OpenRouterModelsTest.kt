package dev.martucc.raybanclaude

import org.junit.Assert.assertEquals
import org.junit.Test

/** Il catalogo di /api/v1/models: solo modelli con strumenti, e si sa chi vede le foto. */
class OpenRouterModelsTest {
  private val json =
      """
      {"data":[
        {"id":"anthropic/claude-opus-5.5","name":"Anthropic: Claude Opus 5.5","supported_parameters":["tools","reasoning"],
         "architecture":{"input_modalities":["text","image"]}},
        {"id":"deepseek/deepseek-v3.2","name":"DeepSeek: DeepSeek V3.2","supported_parameters":["tools"],
         "architecture":{"input_modalities":["text"]}},
        {"id":"anthropic/claude-opus-5.5:batch","name":"Batch","supported_parameters":["tools"]},
        {"id":"some/no-tools","name":"No Tools","supported_parameters":["temperature"]},
        {"name":"missing id","supported_parameters":["tools"]}
      ]}
      """

  @Test
  fun parse_keepsOnlyToolModels_withVisionFlag() {
    val models = OpenRouterModels.parse(json)
    assertEquals(
        listOf(
            OpenRouterModels.Model("anthropic/claude-opus-5.5", "Anthropic: Claude Opus 5.5", vision = true),
            OpenRouterModels.Model("deepseek/deepseek-v3.2", "DeepSeek: DeepSeek V3.2", vision = false),
        ),
        models,
    )
  }

  @Test
  fun filter_matchesAllWordsInIdOrName() {
    val models = OpenRouterModels.parse(json)
    assertEquals(listOf("deepseek/deepseek-v3.2"), OpenRouterModels.filter(models, "deep V3").map { it.id })
    assertEquals(listOf("anthropic/claude-opus-5.5"), OpenRouterModels.filter(models, "claude opus").map { it.id })
    assertEquals(2, OpenRouterModels.filter(models, "").size)
  }
}
