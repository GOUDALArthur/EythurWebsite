package com.example.inazuma.dto

import kotlinx.serialization.Serializable

@Serializable
data class TechniqueLearningDTO(
    val techniqueLearnt: UserCardDTO.TechniqueLearntDTO,
    val newTokenBalance: Long
)
