package com.example.inazuma.service

import com.example.inazuma.dto.PositionDTO
import com.example.inazuma.repository.PositionRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class PositionService(
    private val positionRepository: PositionRepository
) {

    fun getAllPositions(): List<PositionDTO> = transaction(InazumaDatabaseFactory.db) {
        val positions = positionRepository.getAllPositions()
        positions.map { PositionDTO.fromEntity(it) }
    }

}