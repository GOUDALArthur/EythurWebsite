package com.example.inazuma.dto

import com.example.inazuma.entity.Element
import kotlinx.serialization.Serializable

@Serializable
data class ElementDTO (
    val id: Long,
    val label: String,
    val imageUrl: String
) {
    companion object {
        fun fromEntity(element: Element) = ElementDTO(
            id = element.id.value,
            label = element.label,
            imageUrl = element.imageUrl
        )
    }
}