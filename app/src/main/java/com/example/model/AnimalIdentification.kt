package com.example.model

data class AnimalIdentification(
    val commonName: String,
    val scientificName: String,
    val animalGroup: String,
    val breed: String?,
    val breedConfidenceNote: String?,
    val quickSummary: String,
    val habitat: String,
    val dietType: String,
    val foodHabits: String,
    val interestingFacts: List<String>
)

sealed interface AnimalAnalysisOutcome {
    data class AnimalFound(val identification: AnimalIdentification) : AnimalAnalysisOutcome
    data class NotAnAnimal(val message: String) : AnimalAnalysisOutcome
}
