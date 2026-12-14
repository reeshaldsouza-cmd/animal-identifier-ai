package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.model.AnimalAnalysisOutcome
import com.example.model.AnimalIdentification
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AnimalIdRepository"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

private val UNCERTAIN_BREED_TOKENS = setOf(
    "unknown",
    "uncertain",
    "n/a",
    "na",
    "none",
    "not applicable",
    "not available",
    "unspecified",
    "null",
    "-"
)

class AnimalIdentifierRepository {

    private val animalResponseSchema = Schema.obj(
        properties = mapOf(
            "isAnimal" to Schema.boolean(
                description = "True if the image clearly shows one or more animals (wildlife, pets, birds, reptiles, amphibians, fish, insects, marine life, etc.). False if there is no animal in the photo."
            ),
            "notAnimalMessage" to Schema.string(
                description = "If isAnimal is false, write a friendly 1-2 sentence message explaining what appears to be in the photo instead and inviting the user to upload a clear photo of an animal.",
                nullable = true
            ),
            "commonName" to Schema.string(
                description = "The animal's common name (e.g., Red Fox, Golden Retriever, Monarch Butterfly). Empty string if isAnimal is false."
            ),
            "scientificName" to Schema.string(
                description = "The scientific Latin species name (e.g., Vulpes vulpes, Canis lupus familiaris). Empty string if isAnimal is false."
            ),
            "animalGroup" to Schema.string(
                description = "Broad animal category such as Mammal, Bird, Reptile, Amphibian, Fish, Insect, Arachnid, or Marine Invertebrate. Empty string if isAnimal is false."
            ),
            "breed" to Schema.string(
                description = "Specific breed or distinct subspecies ONLY if clearly and confidently identifiable from the photo. Must be null if this is a wild species without breeds, a mixed breed, or if visual evidence is uncertain. Never guess or invent a breed.",
                nullable = true
            ),
            "breedConfidenceNote" to Schema.string(
                description = "Short honest note about breed identification (e.g., why breed is not applicable for a wild species, or why the exact breed cannot be confirmed with certainty).",
                nullable = true
            ),
            "quickSummary" to Schema.string(
                description = "A warm, beginner-friendly 1-2 sentence introduction to the identified animal."
            ),
            "habitat" to Schema.string(
                description = "Clear 2-3 sentence description of the animal's natural habitat, geographic regions, and typical environment."
            ),
            "dietType" to Schema.string(
                description = "One-word or two-word diet classification such as Herbivore, Carnivore, Omnivore, Insectivore, or Nectarivore."
            ),
            "foodHabits" to Schema.string(
                description = "Clear 2-3 sentence description of what the animal eats and how it hunts, grazes, or forages."
            ),
            "interestingFacts" to Schema.array(
                items = Schema.string(),
                description = "3 to 4 genuinely fascinating, accurate, beginner-friendly facts about this animal."
            )
        ),
        optionalProperties = listOf("notAnimalMessage", "breed", "breedConfidenceNote")
    )

    private val zoologicalSystemInstruction = content {
        text(
            """
            You are an expert zoologist, veterinarian, and friendly wildlife educator powering the "Animal Identifier AI" app.
            Carefully examine the user's photo and return strictly valid JSON matching the requested schema.

            Strict accuracy rules:
            1. If the photo does NOT contain an animal (for example: only plants, landscapes, food, vehicles, furniture, buildings, text, people without animals, or an image too blurry to recognize an animal), set "isAnimal" to false and provide a warm, helpful "notAnimalMessage" briefly noting what appears in the image and encouraging a clear animal photo.
            2. If an animal IS present, set "isAnimal" to true and accurately identify its common name, scientific species name, animal group, habitat, diet type, food habits, a concise summary, and 3 to 4 genuinely interesting facts.
            3. NEVER invent or guess a breed when uncertain. Only populate "breed" when it is a domestic animal breed (e.g., Golden Retriever, Siamese, Friesian) or visually unmistakable subspecies AND you have high visual confidence. Otherwise set "breed" to null and explain honestly in "breedConfidenceNote" (for example: "Wild species — breed classification does not apply" or "Visual features are not distinct enough to confirm a specific breed").
            4. Keep all explanations welcoming, vivid, and easy for beginners to enjoy.
            """.trimIndent()
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = animalResponseSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = zoologicalSystemInstruction
        )

    private val primaryModel by lazy {
        createModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.MINIMAL)
    }

    suspend fun identifyAnimal(bitmap: Bitmap): AnimalAnalysisOutcome {
        val prompt = content {
            image(bitmap)
            text(
                "Identify the animal in this photo. Return its name, scientific species, breed only if confidently identifiable, natural habitat, food habits, and interesting facts. If there is no animal in this photo, set isAnimal to false with a helpful message."
            )
        }

        val jsonText = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("Gemini AI returned an empty response.")
        }

        return parseOutcome(jsonText)
    }

    private fun parseOutcome(jsonString: String): AnimalAnalysisOutcome {
        val json = JSONObject(jsonString)
        val isAnimal = json.optBoolean("isAnimal", false)

        if (!isAnimal) {
            val helpfulMessage = json.optNullableString("notAnimalMessage")
                ?.takeIf { it.isNotBlank() }
                ?: "No animal was detected in this photo. Try uploading a clear, well-lit photo where the animal is easy to see."
            return AnimalAnalysisOutcome.NotAnAnimal(helpfulMessage)
        }

        val commonName = json.optString("commonName").trim()
        if (commonName.isEmpty()) {
            val fallbackMessage = json.optNullableString("notAnimalMessage")
                ?.takeIf { it.isNotBlank() }
                ?: "We couldn't clearly recognize an animal in this photo. Try another clearer angle or closer shot."
            return AnimalAnalysisOutcome.NotAnAnimal(fallbackMessage)
        }

        val scientificName = json.optString("scientificName").trim()
        val animalGroup = json.optString("animalGroup").trim().ifEmpty { "Animal" }
        val rawBreed = json.optNullableString("breed")?.trim()
        val cleanedBreed = rawBreed?.takeIf { candidate ->
            candidate.isNotBlank() && candidate.lowercase() !in UNCERTAIN_BREED_TOKENS
        }
        val breedNote = json.optNullableString("breedConfidenceNote")?.trim()?.takeIf { it.isNotBlank() }
        val quickSummary = json.optString("quickSummary").trim()
        val habitat = json.optString("habitat").trim()
        val dietType = json.optString("dietType").trim().ifEmpty { "Varied Diet" }
        val foodHabits = json.optString("foodHabits").trim()

        val factsArray = json.optJSONArray("interestingFacts")
        val facts = buildList {
            if (factsArray != null) {
                for (i in 0 until factsArray.length()) {
                    val fact = factsArray.optString(i).trim()
                    if (fact.isNotEmpty()) add(fact)
                }
            }
        }

        return AnimalAnalysisOutcome.AnimalFound(
            AnimalIdentification(
                commonName = commonName,
                scientificName = scientificName,
                animalGroup = animalGroup,
                breed = cleanedBreed,
                breedConfidenceNote = breedNote,
                quickSummary = quickSummary,
                habitat = habitat,
                dietType = dietType,
                foodHabits = foodHabits,
                interestingFacts = facts
            )
        )
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() && it.lowercase() != "null" }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }
}
