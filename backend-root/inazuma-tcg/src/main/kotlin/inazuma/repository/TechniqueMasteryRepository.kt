package com.example.inazuma.repository

import com.example.inazuma.entity.TechniqueMastery

class TechniqueMasteryRepository {

    fun getAllMasteries(): List<TechniqueMastery> {
        return TechniqueMastery.all().toList()
    }

}