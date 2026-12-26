package com.example.inazuma.repository

import com.example.inazuma.entity.Element

class ElementRepository {

    fun getAllElements(): List<Element> {
        return Element.all().toList()
    }

}