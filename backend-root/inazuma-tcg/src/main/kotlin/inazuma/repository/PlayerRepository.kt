package com.example.inazuma.repository

import com.example.inazuma.entity.PlayerVariant
import com.example.inazuma.entity.PlayerVariants
import org.jetbrains.exposed.dao.with
import org.jetbrains.exposed.sql.selectAll

class PlayerRepository {

    fun getAllPlayers(): List<PlayerVariant> {
        val query = PlayerVariants
            .selectAll()
        return PlayerVariant.wrapRows(query)
            .with(
                PlayerVariant::position,
                PlayerVariant::secondPosition,
                PlayerVariant::player,
                PlayerVariant::techniques
            )
            .toList()
    }

}