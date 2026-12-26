package com.example.inazuma.repository

import com.example.inazuma.entity.Position

class PositionRepository {

    fun getAllPositions(): List<Position> {
        return Position.all().toList()
    }

}