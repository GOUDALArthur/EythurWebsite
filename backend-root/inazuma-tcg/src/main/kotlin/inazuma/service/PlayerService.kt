package com.example.inazuma.service

import com.example.inazuma.dto.PlayerVariantDTO
import com.example.inazuma.repository.PlayerRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class PlayerService(
    private val playerRepository: PlayerRepository
) {

    fun getAllPlayers(): List<PlayerVariantDTO> = transaction(InazumaDatabaseFactory.db) {
        val players = playerRepository.getAllPlayers()
        players.map { PlayerVariantDTO.fromEntity(it) }
    }

}