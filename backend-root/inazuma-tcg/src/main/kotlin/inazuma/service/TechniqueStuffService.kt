package com.example.inazuma.service

import com.example.inazuma.dto.TechniqueMasteryDTO
import com.example.inazuma.dto.TechniqueTypeDTO
import com.example.inazuma.repository.TechniqueMasteryRepository
import com.example.inazuma.repository.TechniqueTypeRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class TechniqueStuffService(
    private val techniqueTypeRepository: TechniqueTypeRepository,
    private val techniqueMasteryRepository: TechniqueMasteryRepository
) {

    fun getAllTypes(): List<TechniqueTypeDTO> = transaction(InazumaDatabaseFactory.db) {
        val types = techniqueTypeRepository.getAllTypes()
        types.map { TechniqueTypeDTO.fromEntity(it) }
    }

    fun getAllMasteries(): List<TechniqueMasteryDTO> = transaction(InazumaDatabaseFactory.db) {
        val masteries = techniqueMasteryRepository.getAllMasteries()
        masteries.map { TechniqueMasteryDTO.fromEntity(it) }
    }

}