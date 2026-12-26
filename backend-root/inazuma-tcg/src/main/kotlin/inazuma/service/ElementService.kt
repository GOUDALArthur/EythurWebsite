package com.example.inazuma.service

import com.example.inazuma.dto.ElementDTO
import com.example.inazuma.repository.ElementRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class ElementService(
    private val elementRepository: ElementRepository
) {

    fun getAllElements(): List<ElementDTO> = transaction(InazumaDatabaseFactory.db) {
        val elements = elementRepository.getAllElements()
        elements.map { ElementDTO.fromEntity(it) }
    }

}