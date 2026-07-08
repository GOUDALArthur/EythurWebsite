package com.example.auth.entity

import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.UUIDEntity
import org.jetbrains.exposed.dao.UUIDEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.dao.id.UUIDTable
import org.jetbrains.exposed.sql.Table
import java.util.UUID

// === Tables ===

object Roles : LongIdTable("role") {
    val name = varchar("name", 255).uniqueIndex()
}

object Profiles : UUIDTable("profile") {
    val email = varchar("email", 255).nullable()
    val username = varchar("username", 255).nullable()
}

object ProfileRoles : Table("profile_role") {
    val user = reference("profile_id", Profiles)
    val role = reference("role_id", Roles)
    override val primaryKey = PrimaryKey(user, role)
}

// === Entities ===

class Role(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Role>(Roles)
    var name by Roles.name
}

class Profile(id: EntityID<UUID>) : UUIDEntity(id) {
    companion object : UUIDEntityClass<Profile>(Profiles)
    var email by Profiles.email
    var username by Profiles.username
    var roles by Role via ProfileRoles
}