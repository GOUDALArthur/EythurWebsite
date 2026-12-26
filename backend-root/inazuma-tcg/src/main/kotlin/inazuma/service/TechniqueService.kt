package com.example.inazuma.service

import com.example.inazuma.dto.TechniqueDTO
import com.example.inazuma.repository.TechniqueRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class TechniqueService (
    private val techniqueRepository: TechniqueRepository,
    private val techniqueLearningPricing: TechniqueLearningPricing
) {

    fun getAllTechniques(): List<TechniqueDTO> = transaction(InazumaDatabaseFactory.db) {
        val techniques = techniqueRepository.getAllTechniques()
        techniques.map { TechniqueDTO.fromEntity(it, techniqueLearningPricing.getTokenCost(it.mastery.id.value)) }
    }

}
