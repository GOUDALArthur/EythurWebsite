package com.example.inazuma.service

import com.example.inazuma.dto.UserDataDTO
import com.example.inazuma.repository.UserRepository
import java.util.UUID

class UserService(
    private val userRepository: UserRepository
) {

    fun findDataById(userId: String): UserDataDTO? {
        val uuid = try {
            UUID.fromString(userId)
        } catch (e: IllegalArgumentException) {
            return null
        }

        return userRepository.findById(uuid)?.let { UserDataDTO.fromEntity(it) }
    }

    fun findAllData(): List<UserDataDTO> {
        return userRepository.findAll().map { UserDataDTO.fromEntity(it) }
    }
}