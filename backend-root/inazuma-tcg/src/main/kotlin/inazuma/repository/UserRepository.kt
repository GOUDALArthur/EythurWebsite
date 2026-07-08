package com.example.inazuma.repository

import com.example.inazuma.entity.UserData
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class UserRepository {

    fun findById(userId: UUID): UserData? = transaction {
        UserData.findById(userId)
    }

    fun findAll(): List<UserData> = transaction {
        UserData.all().toList()
    }
}