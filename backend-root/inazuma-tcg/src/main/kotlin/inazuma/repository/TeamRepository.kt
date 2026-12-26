package com.example.inazuma.repository

import com.example.inazuma.entity.Team

class TeamRepository {

    fun getAllTeams(): List<Team> {
        return Team.all().toList()
    }

}