package com.example.inazuma.service

import com.example.inazuma.dto.TeamDTO
import com.example.inazuma.repository.TeamRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction

class TeamService(
    private val teamRepository: TeamRepository
) {

    fun getAllTeams(): List<TeamDTO> = transaction(InazumaDatabaseFactory.db) {
        val teams = teamRepository.getAllTeams()
        teams.map { TeamDTO.fromEntity(it) }
    }

}