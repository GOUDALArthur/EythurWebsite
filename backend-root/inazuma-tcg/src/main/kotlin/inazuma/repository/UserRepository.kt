package com.example.inazuma.repository

import com.example.inazuma.entity.UserData
import com.example.inazuma.entity.UserDatas
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

class UserRepository {

    fun findById(userUuid: UUID): UserData? {
        return UserData.findById(userUuid)
    }

    fun findByIdForUpdate(userUuid: UUID): UserData? = UserDatas.selectAll()
        .where { UserDatas.id eq userUuid }
        .forUpdate()
        .singleOrNull()
        ?.let { UserData.wrapRow(it) }
}
