package com.example.inazuma.service

import com.example.inazuma.dto.UserDataDTO
import com.example.inazuma.repository.UserRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class UserService(
    private val userRepository: UserRepository
) {

    fun findDataById(userUuid: UUID): UserDataDTO? = transaction(InazumaDatabaseFactory.db) {
        userRepository.findById(userUuid)?.let { UserDataDTO.fromEntity(it) }
    }
}
