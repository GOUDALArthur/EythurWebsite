package com.example.inazuma.dto

import com.example.inazuma.entity.TechniqueMastery
import kotlinx.serialization.Serializable

@Serializable
data class TechniqueMasteryDTO(
    val id: Long,
    val stepOne: Int,
    val stepTwo: Int
) {
    companion object{
        fun fromEntity(techniqueMastery: TechniqueMastery) = TechniqueMasteryDTO(
            id = techniqueMastery.id.value,
            stepOne = techniqueMastery.stepOne,
            stepTwo = techniqueMastery.stepTwo
        )
    }
}