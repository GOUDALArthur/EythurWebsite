package com.example.inazuma.service

import com.example.inazuma.dto.CardRarityDTO
import com.example.inazuma.repository.CardRarityRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class CardStuffService(
    private val cardRarityRepository: CardRarityRepository
) {

    fun getAllCardRarities(): List<CardRarityDTO> = transaction(InazumaDatabaseFactory.db) {
        val cardRarities = cardRarityRepository.getAllCardRarities()
        cardRarities.map { CardRarityDTO.fromEntity(it) }
    }

}