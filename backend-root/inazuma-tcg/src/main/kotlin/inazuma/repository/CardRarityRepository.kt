package com.example.inazuma.repository

import com.example.inazuma.entity.CardRarity

class CardRarityRepository {

    fun getAllCardRarities(): List<CardRarity> {
        return CardRarity.all().toList()
    }

}