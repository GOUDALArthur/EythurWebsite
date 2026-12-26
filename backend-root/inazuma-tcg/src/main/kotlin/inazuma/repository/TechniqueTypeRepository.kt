package com.example.inazuma.repository

import com.example.inazuma.entity.TechniqueType

class TechniqueTypeRepository {

    fun getAllTypes(): List<TechniqueType> {
        return TechniqueType.all().toList()
    }

}